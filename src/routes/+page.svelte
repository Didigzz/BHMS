<script lang="ts">
  import { onMount } from "svelte";
  import { daysUntilDue, getPaymentStatus } from "$lib/tenants/payment-status";
  import { getDb } from "$lib/db/db";
  import { ROOM_STATUS_SQL, type RoomStatus } from "$lib/rooms/room-status";
  import type { BoarderSheetRoom } from "$lib/rooms/rooms";
  import StatCards from "../lib/dashboard/StatCards.svelte";
  import DashboardRoomCard from "../lib/dashboard/DashboardRoomCard.svelte";
  import RoomDetailSheet from "$lib/rooms/room-sheet/RoomDetailSheet.svelte";
  import EarningsCard from "../lib/dashboard/EarningsCard.svelte";
  import { currentMonthKey, type EarningsPayment, type EarningsTenant } from "$lib/reports/earnings";
  import type { DashboardRoom, TenantChip } from "../lib/dashboard/types";

  import BrandLogo from "$lib/ui/BrandLogo.svelte";
  import SkeletonList from "$lib/ui/SkeletonList.svelte";
  import { bucketOf } from "$lib/tenants/tenant-filter";


  let snapshot = $state.raw<{
    rooms: DashboardRoom[];
    earningsTenants: EarningsTenant[];
    earningsPayments: EarningsPayment[];
  } | null>(null);
  const rooms = $derived(snapshot?.rooms ?? []);
  let latestLoad = 0;
  let loading = $state(true);
  let loadError: string | null = $state(null);
  let earningsMonth = $state(currentMonthKey());

  // Boarder detail sheet — which room's boarders are on display (read-only).
  let detailRoom: BoarderSheetRoom | null = $state(null);

  /** Map a dashboard room onto the shape the boarder sheet needs. */
  function openDetail(room: DashboardRoom) {
    detailRoom = {
      id: room.id,
      room_number: room.room_number,
      capacity: room.capacity,
      monthly_rate: room.monthly_rate,
      status: room.status,
      occupied_beds: room.occupied_beds,
      held_beds: room.held_beds,
    };
  }

  // A room-sheet mutation or retry refreshes rooms and earnings together.
  // Keep the cards (and any open sheet or receipt) mounted until it finishes.
  async function loadDashboard() {
    const request = ++latestLoad;
    loading = true;
    try {
      const db = await getDb();
      const roomRows = await db.select<
        {
          id: number;
          room_number: string;
          capacity: number;
          monthly_rate: number;
          status: RoomStatus;
          occupied_beds: number;
        }[]
      >(`SELECT r.id, r.room_number, r.capacity, r.monthly_rate, ${ROOM_STATUS_SQL} AS status,
                COALESCE((SELECT SUM(t.beds_occupied) FROM tenants t WHERE t.room_id = r.id AND t.moved_out_date IS NULL), 0) AS occupied_beds
         FROM rooms r ORDER BY r.id`);
      const tenantRows = await db.select<
        { id: number; room_id: number; name: string; due_date: string; last_paid_date: string | null }[]
      >("SELECT id, room_id, name, due_date, last_paid_date FROM tenants WHERE moved_out_date IS NULL ORDER BY name");
      const reservationRows = await db.select<
        { room_id: number; name: string; hold_type: string; bed_count: number | null }[]
      >("SELECT room_id, name, hold_type, bed_count FROM reservations WHERE status = 'active'");
      // Monthly earnings data: every tenant (incl. archived, for mid-month
      // move-outs) with their rate, plus all payment coverage.
      const earningsTenants = await db.select<EarningsTenant[]>(
        `SELECT t.id, t.name, r.room_number, t.move_in_date, t.moved_out_date,
                COALESCE(t.monthly_rate, r.monthly_rate) AS rate
         FROM tenants t JOIN rooms r ON r.id = t.room_id`
      );
      const earningsPayments = await db.select<EarningsPayment[]>(
        "SELECT tenant_id, amount, covers_month, due_date FROM payments"
      );

      const byRoom = new Map<number, TenantChip[]>();
      for (const t of tenantRows) {
        const chip: TenantChip = {
          id: t.id,
          name: t.name,
          dueDate: t.due_date,
          lastPaidDate: t.last_paid_date,
          status: getPaymentStatus(t.due_date, new Date(), t.last_paid_date),
          daysUntil: daysUntilDue(t.due_date, new Date(), t.last_paid_date),
        };
        const list = byRoom.get(t.room_id) ?? [];
        list.push(chip);
        byRoom.set(t.room_id, list);
      }

      // A room may now hold several active reservations: track the whole-room
      // hold's name separately from the summed partial bed counts.
      const byReservation = new Map<number, { whole_name: string | null; held_beds: number }>();
      for (const r of reservationRows) {
        const entry = byReservation.get(r.room_id) ?? { whole_name: null, held_beds: 0 };
        if (r.hold_type === "whole") entry.whole_name = entry.whole_name ?? r.name;
        else entry.held_beds += r.bed_count ?? 0;
        byReservation.set(r.room_id, entry);
      }

      const rooms = roomRows.map((r) => {
        const tenants = byRoom.get(r.id) ?? [];
        const holds = byReservation.get(r.id);
        return {
          ...r,
          whole_hold_name: holds?.whole_name ?? null,
          held_beds: holds?.held_beds ?? 0,
          tenants,
        };
      });
      if (request !== latestLoad) return;
      snapshot = { rooms, earningsTenants, earningsPayments };
      loadError = null;
    } catch (e) {
      if (request === latestLoad) loadError = `Failed to load dashboard: ${String(e)}`;
    } finally {
      if (request === latestLoad) loading = false;
    }
  }

  onMount(loadDashboard);


  // Stat cards count people (chips), not beds — a multi-bed tenant is still
  // one tenant.
  const totalTenants = $derived(rooms.reduce((acc, r) => acc + r.tenants.length, 0));
  const occupiedRooms = $derived(rooms.filter((r) => r.tenants.length > 0).length);
  // Counts use the same buckets as the tenants page filters they link to.
  const dueCount = $derived(
    rooms.reduce(
      (acc, r) =>
        acc +
        r.tenants.filter(
          (t) => bucketOf({ due_date: t.dueDate, last_paid_date: t.lastPaidDate }) === "due"
        ).length,
      0
    )
  );
  const dueSoonCount = $derived(
    rooms.reduce(
      (acc, r) =>
        acc +
        r.tenants.filter(
          (t) => bucketOf({ due_date: t.dueDate, last_paid_date: t.lastPaidDate }) === "due-soon"
        ).length,
      0
    )
  );
</script>

<main>
  <header class="page-header dashboard-head">
    <div class="brand-row"><BrandLogo size={30} /></div>

    <h1>Dashboard</h1>

  </header>

  {#if loadError}
    <div class="alert" role="alert">
      {loadError}
      {#if snapshot}Showing the last loaded dashboard.{/if}
      <button type="button" class="btn btn-small" onclick={loadDashboard} disabled={loading}>
        {loading ? "Retrying…" : "Retry"}
      </button>
    </div>
  {/if}

  {#if !snapshot && loading}
    <SkeletonList count={3} lines={3} hero />
  {:else if snapshot}
    <EarningsCard tenants={snapshot.earningsTenants} payments={snapshot.earningsPayments} bind:month={earningsMonth} />

    {#if rooms.length > 0}
      <StatCards roomCount={rooms.length} tenantCount={totalTenants} occupiedCount={occupiedRooms} />

      {#if dueCount + dueSoonCount > 0}
        <section class="attention" aria-labelledby="attention-title">
          <h2 class="eyebrow" id="attention-title">Needs attention</h2>
          <div class="attention-grid">
            {#if dueCount > 0}
              <a class="attention-item overdue" href="/tenants?status=due">

                <span class="attention-body">
                  <strong>{dueCount} due today or overdue</strong>
                  <span>Review unpaid rent</span>
                </span>
                <span class="attention-chevron" aria-hidden="true">›</span>
              </a>
            {/if}
            {#if dueSoonCount > 0}
              <a class="attention-item soon" href="/tenants?status=due-soon">

                <span class="attention-body">
                  <strong>{dueSoonCount} due soon</strong>
                  <span>Review upcoming rent</span>
                </span>
                <span class="attention-chevron" aria-hidden="true">›</span>
              </a>
            {/if}
          </div>
        </section>
      {/if}

      <div class="section-head">
        <h2>Rooms</h2>
        <span class="count">{rooms.length} total</span>
      </div>


      <ul class="list-stack">
        {#each rooms as room (room.id)}
          <DashboardRoomCard room={room} onView={openDetail} />
        {/each}
      </ul>
    {:else}
      <div class="card empty">
        <p class="muted">
          No rooms yet. Add your first room from the Rooms tab and your tenants will appear here.
        </p>
      </div>
    {/if}
  {/if}

  {#if detailRoom}
    <!-- `detailRoom` is a snapshot and stays the same object across refreshes:
         rebuilding it would remount the sheet and close an open receipt. -->
    <RoomDetailSheet room={detailRoom} onClose={() => (detailRoom = null)} onDataChanged={loadDashboard} />
  {/if}
</main>

<style>
  /* The app introduces itself here, then names the screen. */
  .brand-row {
    margin-bottom: var(--space-3);
  }


  .attention {
    margin-bottom: var(--space-4);
  }

  .attention-grid {
    display: grid;
    gap: var(--space-2);
  }

  .attention-item {
    display: flex;
    align-items: center;
    gap: var(--space-3);
    padding: var(--space-3) var(--space-4);
    background: var(--card);
    color: var(--label-2);
    border: 1px solid var(--separator);
    border-radius: var(--radius-card);
    text-decoration: none;
    -webkit-tap-highlight-color: transparent;
    transition:
      transform 0.12s cubic-bezier(0.23, 1, 0.32, 1),
      opacity 0.12s ease;
  }

  .attention-item:active {
    transform: scale(0.99);
    opacity: 0.85;
  }

  .overdue strong {
    color: var(--red-deep);
  }

  .soon strong {
    color: var(--amber-deep);
  }

  .attention-body {
    display: flex;
    flex-direction: column;
    gap: 1px;
    flex: 1;
    min-width: 0;
  }

  .attention-body strong {
    font-size: 0.92rem;
    font-weight: 700;
  }

  .attention-body span {
    font-size: 0.78rem;
    font-weight: 600;

  }

  .attention-chevron {
    font-size: 1.35rem;
    line-height: 1;

  }


</style>
