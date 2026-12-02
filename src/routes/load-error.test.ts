import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, within } from "@testing-library/svelte";
import { closeDb, getDb } from "$lib/db/db";
import type { Tenant } from "$lib/tenants/types";
import { phpPeso } from "$lib/ui/format";
import Dashboard from "./+page.svelte";
import Tenants from "./tenants/+page.svelte";
import Rooms from "./rooms/+page.svelte";

const mocks = vi.hoisted(() => ({ load: vi.fn(), url: new URL("http://localhost/tenants") }));
vi.mock("@tauri-apps/plugin-sql", () => ({ default: { load: mocks.load } }));
vi.mock("$app/navigation", () => ({ goto: vi.fn() }));
vi.mock("$app/state", () => ({ page: { get url() { return mocks.url; } } }));
vi.mock("$lib/ui/toast.svelte", () => ({ pushToast: vi.fn() }));

const db = { select: vi.fn(), execute: vi.fn(), close: vi.fn() };
const failure = new Error("read interrupted");
const room = {
  id: 1, room_number: "Room A", capacity: 4, monthly_rate: 2500, maintenance: 0,
  status: "Occupied", occupied_beds: 1, whole_reservations: 0, held_beds: 0,
};

function iso(days: number) {
  const d = new Date();
  d.setDate(d.getDate() + days);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

function tenant(overrides: Partial<Tenant> = {}): Tenant {
  return {
    id: 1, name: "Ana", contact: "0917", room_id: room.id, room_number: room.room_number,
    beds_occupied: 1, monthly_rate: 2500, move_in_date: "2000-01-01", due_date: iso(0),
    last_paid_date: null, moved_out_date: null, deposit_amount: null, deposit_refunded: 0,
    advance_months: 0, advance_held: 0, deposit_held: 0, amenity_balance: 0, ...overrides,
  };
}

// Each page performs an ordered group of reads. Fail a late read, after it has
// received different rows for the first one, to expose partial publications.
function reads(...results: (unknown[] | Error)[]) {
  for (const result of results) {
    if (result instanceof Error) db.select.mockRejectedValueOnce(result);
    else db.select.mockResolvedValueOnce(result);
  }
}

beforeEach(() => {
  db.select.mockReset().mockRejectedValue(new Error("Unexpected SELECT"));
  db.execute.mockReset().mockResolvedValue({ rowsAffected: 1 });
  mocks.load.mockReset().mockResolvedValue(db);
  mocks.url = new URL("http://localhost/tenants?status=due");
});
afterEach(closeDb);

function retry() {
  return fireEvent.click(screen.getByRole("button", { name: "Retry" }));
}

describe("Tenants read failures", () => {
  it("waits for the first complete read before showing controls or freezing a deep-linked bucket", async () => {
    reads([tenant({ id: 9, name: "Partial row" })], failure);
    render(Tenants);
    expect((await screen.findByRole("alert")).textContent).toContain("read interrupted");
    expect(screen.queryByText("Partial row")).toBeNull();
    expect(screen.queryByText(/No tenants/)).toBeNull();
    expect(screen.queryByRole("group", { name: "Tenant view" })).toBeNull();
    expect(screen.queryByRole("button", { name: /add tenant/i })).toBeNull();

    reads([tenant(), tenant({ id: 2, name: "Paid tenant", last_paid_date: iso(0), due_date: iso(30) })], [room]);
    await retry();
    expect(await screen.findByText("Ana")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Active 2" })).toBeTruthy();
    expect(screen.queryByText("Paid tenant")).toBeNull();
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("retains the tenant list on a failed post-save refresh and keeps the original bucket membership on retry", async () => {
    reads([tenant()], [room]);
    render(Tenants);
    await fireEvent.click(await screen.findByRole("button", { name: "More options for Ana" }));
    await fireEvent.click(screen.getByRole("button", { name: "Edit" }));

    const updated = tenant({ name: "Ana updated", last_paid_date: iso(0), due_date: iso(30) });
    reads([updated], failure);
    await fireEvent.click(screen.getByRole("button", { name: "Save" }));
    expect((await screen.findByRole("alert")).textContent).toContain("last loaded");
    expect(screen.getByText("Ana")).toBeTruthy();
    expect(screen.queryByText("Ana updated")).toBeNull();

    reads([updated, tenant({ id: 2, name: "Newly due" })], [room]);
    await retry();
    expect(await screen.findByText("Ana updated")).toBeTruthy();
    expect(screen.queryByText("Newly due")).toBeNull();
    expect(screen.queryByRole("alert")).toBeNull();
    expect(db.execute).toHaveBeenCalledTimes(1);
  });
});

describe("Dashboard read failures", () => {
  it("shows the zero/empty dashboard only after a successful empty read", async () => {
    reads([], [], [], [], failure);
    render(Dashboard);
    expect((await screen.findByRole("alert")).textContent).toContain("read interrupted");
    expect(screen.queryByText("Monthly earnings")).toBeNull();
    expect(screen.queryByText(/No rooms yet/)).toBeNull();
    expect(screen.queryByRole("button", { name: /breakdown/i })).toBeNull();

    reads([], [], [], [], []);
    await retry();
    expect(await screen.findByText(/No rooms yet/)).toBeTruthy();
    expect(screen.getByText("Monthly earnings")).toBeTruthy();
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("preserves both earnings and rooms after a failed sheet refresh, then replaces both on retry", async () => {
    const ana = tenant();
    const overdue = tenant({ id: 2, name: "Ben", due_date: iso(-2) });
    // Past the midpoint of a paid period, but still more than 14 days out.
    const soon = tenant({ id: 3, name: "Cal", last_paid_date: iso(-60), due_date: iso(20) });
    const earning = { ...ana, rate: 2500 };
    reads([room], [ana, overdue, soon], [], [earning], []);
    render(Dashboard);
    const dueLink = await screen.findByRole("link", { name: /2 due today or overdue/i });
    expect(dueLink.getAttribute("href")).toBe("/tenants?status=due");
    const soonLink = screen.getByRole("link", { name: /1 due soon/i });
    expect(soonLink.getAttribute("href")).toBe("/tenants?status=due-soon");
    expect(soonLink.textContent).not.toMatch(/\d+ days/i);

    reads([ana], []); // Open the room sheet and change the bed count.
    await fireEvent.click(screen.getByRole("button", { name: "View details for Room A" }));
    const sheet = screen.getByRole("dialog");
    await fireEvent.click(await within(sheet).findByRole("button", { name: /Ana —/ }));
    await fireEvent.click(within(sheet).getByRole("button", { name: "More beds" }));
    const updatedRoom = { ...room, occupied_beds: 2, room_number: "Room B" };
    const updatedEarning = { ...earning, rate: 3100 };
    reads([{ ...ana, beds_occupied: 2 }], []); // The sheet refreshes itself first.
    reads([updatedRoom], [ana], [], [updatedEarning], failure);
    await fireEvent.click(within(sheet).getByRole("button", { name: "Apply" }));
    expect((await screen.findByRole("alert")).textContent).toContain("last loaded");
    expect(screen.getByRole("button", { name: "View details for Room A" })).toBeTruthy();
    const expected = screen.getByText("Expected").nextElementSibling;
    expect(expected?.textContent).toBe(phpPeso(2500));
    expect(screen.getByRole("dialog")).toBe(sheet);

    reads([updatedRoom], [ana], [], [updatedEarning], []);
    await retry();
    expect(await screen.findByRole("button", { name: "View details for Room B" })).toBeTruthy();
    expect(expected?.textContent).toBe(phpPeso(3100));
    expect(screen.queryByRole("alert")).toBeNull();
    expect(screen.getByRole("dialog")).toBe(sheet);
  });
});

it("refreshes the Rooms list after changing occupancy in its details sheet", async () => {
  const ana = tenant();
  reads([room], [ana]);
  render(Rooms);
  const card = await screen.findByRole("button", { name: "View boarders in Room A" });
  reads([ana], []);
  await fireEvent.click(card);
  const sheet = screen.getByRole("dialog");
  await fireEvent.click(await within(sheet).findByRole("button", { name: /Ana —/ }));
  await fireEvent.click(within(sheet).getByRole("button", { name: "More beds" }));
  reads([{ ...ana, beds_occupied: 2 }], [], [{ ...room, occupied_beds: 2 }], [ana]);
  await fireEvent.click(within(sheet).getByRole("button", { name: "Apply" }));
  expect(await within(card).findByText(/2\/4 beds occupied/)).toBeTruthy();
});

it("shares an in-flight Database.load and opens a fresh singleton after rejection", async () => {
  mocks.load.mockRejectedValueOnce(failure);
  const first = getDb();
  expect(getDb()).toBe(first);
  await expect(first).rejects.toBe(failure);
  const retry = getDb();
  await expect(retry).resolves.toBe(db);
  expect(getDb()).toBe(retry);
  expect(mocks.load).toHaveBeenCalledTimes(2);
});
