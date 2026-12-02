<script lang="ts">
  import { badgeClass } from "$lib/rooms/room-status";
  import { paymentLabel } from "$lib/tenants/payment-status";
  import { phpPeso } from "$lib/ui/format";
  import { effectiveOccupancy, pct } from "$lib/rooms/rooms";
  import type { DashboardRoom } from "./types";

  let {
    room,
    onView,
  }: {
    room: DashboardRoom;
    onView: (r: DashboardRoom) => void;
  } = $props();

  const MAX_CHIPS = 3;
  const visibleChips = $derived(room.tenants.slice(0, MAX_CHIPS));
  const hiddenCount = $derived(room.tenants.length - visibleChips.length);
</script>

<li class="card room-item">
  <div class="room-top">
    <h3>{room.room_number}</h3>
    <span class="badge {badgeClass(room.status)}">{room.status}</span>
  </div>

  {#if room.whole_hold_name}
    <p class="reserved-line">Reserved — <strong>{room.whole_hold_name}</strong></p>
  {/if}

  <div class="occupancy">
    <p>
      {room.occupied_beds}/{room.capacity} bed{room.occupied_beds === 1 ? "" : "s"} occupied
      {#if room.held_beds > 0}
        · +{room.held_beds} bed{room.held_beds === 1 ? "" : "s"} held
      {/if}
    </p>
    <div class="progress-track" aria-hidden="true">
      <div
        class="progress-fill"
        style:transform={`scaleX(${pct(effectiveOccupancy(room.occupied_beds, room.held_beds), room.capacity) / 100})`}
      ></div>
    </div>
  </div>

  {#if room.tenants.length === 0}
    <p class="no-tenants">No tenants yet</p>
  {:else}
    <ul class="tenant-name-list">
      {#each visibleChips as tenant (tenant.id)}
        <li class="tenant-chip chip-{tenant.status}">
          {tenant.name} · {paymentLabel(tenant.status, tenant.dueDate, new Date(), tenant.lastPaidDate)}
        </li>
      {/each}
      {#if hiddenCount > 0}
        <li class="more-chip">+{hiddenCount} more</li>
      {/if}
    </ul>
  {/if}

  <div class="room-footer">
    <p class="room-rate">{phpPeso(room.monthly_rate)}<span>/month</span></p>
    <button type="button" class="view-details" aria-label={`View details for ${room.room_number}`} onclick={() => onView(room)}>
      View details <span aria-hidden="true">›</span>
    </button>
  </div>
</li>

<style>
  .room-item {
    position: relative;
    display: grid;
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .room-top,
  .room-footer {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-2);
    flex-wrap: wrap;
  }

  .room-top h3 {
    margin: 0;
    font-size: 1.1rem;
    font-weight: 700;
    letter-spacing: -0.02em;
    overflow-wrap: anywhere;
  }

  .room-item p {
    margin: 0;
  }

  .occupancy,
  .no-tenants {
    color: var(--label-2);
    font-size: 0.9rem;
  }

  .progress-track {
    height: 6px;
    margin-top: var(--space-1);
    border-radius: var(--radius-pill);
    background: var(--fill);
    overflow: hidden;
  }

  .progress-fill {
    height: 100%;
    border-radius: inherit;
    background: var(--label-2);
    transform-origin: left;
    transition: transform 0.2s cubic-bezier(0.23, 1, 0.32, 1);
  }

  .tenant-name-list {
    list-style: none;
    margin: 0;
    padding: 0;
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--space-1) var(--space-2);
    font-size: 0.82rem;
    font-weight: 600;
  }

  .tenant-chip {
    padding: 3px var(--space-2);
    border-radius: var(--radius-pill);
    overflow-wrap: anywhere;
  }

  .chip-green {
    background: var(--green-soft);
    color: var(--green-deep);
  }
  .chip-yellow {
    background: var(--amber-soft);
    color: var(--amber-deep);
  }
  .chip-red {
    background: var(--red-soft);
    color: var(--red-deep);
  }

  .more-chip,
  .room-rate span {
    color: var(--label-2);
    font-weight: 500;
  }

  .room-rate {
    font-size: 0.95rem;
    font-weight: 700;
    font-variant-numeric: tabular-nums;
  }

  .view-details {
    border: 0;
    padding: 0;
    background: transparent;
    color: var(--accent-deep);
    font: inherit;
    font-size: 0.85rem;
    font-weight: 600;
    cursor: pointer;
  }

  /* Stretch the native button's hit area while leaving the summary readable. */
  .view-details::after {
    content: "";
    position: absolute;
    inset: 0;
    border-radius: var(--radius-card);
  }

  .view-details:focus-visible::after {
    outline: 2px solid var(--accent);
    outline-offset: 2px;
  }

  .view-details:active {
    text-decoration: underline;
  }

  @media (hover: hover) {
    .view-details:hover {
      text-decoration: underline;
    }
  }

  @media (prefers-reduced-motion: reduce) {
    .progress-fill {
      transition: none;
    }
  }
</style>
