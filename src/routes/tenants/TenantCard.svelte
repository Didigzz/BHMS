<script lang="ts">
  import { getPaymentStatus, paymentLabel } from "$lib/tenants/payment-status";
  import { roomLabel } from "$lib/ui/format";
  import type { Tenant } from "$lib/tenants/types";
  import Icon from "$lib/ui/Icon.svelte";
  import ChevronRight from "@lucide/svelte/icons/chevron-right";
  import Ellipsis from "@lucide/svelte/icons/ellipsis";

  let {
    tenant, archived = false, expanded = false, onPay, onHistory, onEdit,
    onMoveOut, onDepositRefunded, onDelete, onToggleMore, onOpenDetails,
  }: {
    tenant: Tenant;
    archived?: boolean;
    expanded?: boolean;
    onPay?: (t: Tenant) => void;
    onHistory: (t: Tenant) => void;
    onEdit?: (t: Tenant) => void;
    onMoveOut?: (t: Tenant) => void;
    onDepositRefunded?: (t: Tenant) => void;
    onDelete?: (t: Tenant) => void;
    onToggleMore?: (t: Tenant) => void;
    onOpenDetails?: (t: Tenant) => void;
  } = $props();

  const status = $derived(getPaymentStatus(tenant.due_date, new Date(), tenant.last_paid_date));
  const statusLabel = $derived(paymentLabel(status, tenant.due_date, new Date(), tenant.last_paid_date));
  const panelId = $derived(`tenant-more-${tenant.id}`);
</script>

<li class="card tenant-item">
  <div class="tenant-heading">
    <button type="button" class="tenant-details" onclick={() => onOpenDetails?.(tenant)}>
      <span class="name"><strong>{tenant.name}</strong><Icon icon={ChevronRight} size={16} /></span>
      <span class="room">{roomLabel(tenant.room_number)}</span>
    </button>
    <button type="button" class="more-toggle" aria-label={`More options for ${tenant.name}`}
      title="More options" aria-expanded={expanded} aria-controls={panelId} onclick={() => onToggleMore?.(tenant)}>
      <Icon icon={Ellipsis} size={20} />
    </button>
  </div>

  {#if !archived}
    <div class="payment-row">
      <span class="status" class:attention={status === 'yellow'} class:overdue={status === 'red'}>{statusLabel}</span>
      {#if onPay}
        <button type="button" class="record-payment" onclick={() => onPay(tenant)}><span>Record payment</span></button>
      {/if}
    </div>
  {/if}

  <div id={panelId} hidden={!expanded}>
    <div class="options">
      <button type="button" onclick={() => onHistory(tenant)}>History</button>
      {#if !archived && onEdit}
        <button type="button" onclick={() => onEdit(tenant)}>Edit</button>
      {/if}
      {#if !archived && onMoveOut}
        <button type="button" onclick={() => onMoveOut(tenant)}>Move out</button>
      {/if}
      {#if archived && tenant.deposit_held > 0 && tenant.deposit_refunded === 0 && onDepositRefunded}
        <button type="button" onclick={() => onDepositRefunded(tenant)}>Deposit refunded</button>
      {/if}
      {#if archived && onDelete}
        <button type="button" class="danger" onclick={() => onDelete(tenant)}>Delete</button>
      {/if}
    </div>
  </div>
</li>

<style>
  .tenant-item button {
    background: transparent;
    border: 0;
    border-radius: var(--radius-control);
    color: inherit;
    font: inherit;
    min-height: 44px;
    cursor: pointer;
  }
  .tenant-item button:focus-visible { outline: 2px solid var(--accent); }
  .tenant-item button:active { background: var(--fill); }
  .tenant-heading, .payment-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-2);
  }
  .tenant-item .tenant-details {
    flex: 1;
    min-width: 0;
    padding: 0;
    text-align: start;
  }
  .name { display: flex; align-items: center; gap: var(--space-1); color: var(--label-2); }
  .name strong { font-size: 1.0625rem; line-height: 1.3; color: var(--label); overflow-wrap: anywhere; }
  .room { display: block; margin-top: var(--space-1); color: var(--label-2); font-size: .875rem; overflow-wrap: anywhere; }
  .tenant-item .more-toggle { display: grid; place-items: center; min-width: 44px; color: var(--label-2); }
  .more-toggle[aria-expanded="true"] { background: var(--fill); }
  .payment-row { flex-wrap: wrap; margin-top: var(--space-2); }
  .status {
    color: var(--label-2);
    font-size: .8125rem;
    font-weight: 600;
    font-variant-numeric: tabular-nums;
  }
  .status.attention { color: var(--amber-deep); }
  .status.overdue, .options .danger { color: var(--red-deep); }
  .tenant-item .record-payment {
    display: inline-grid;
    align-items: center;
    margin-inline-start: auto;
    max-width: 100%;
    padding: 0;
    font-size: .875rem;
    font-weight: 600;
    color: var(--accent-deep);
  }
  .record-payment span { background: var(--accent-soft); border-radius: var(--radius-control); padding: .375em .875em; }
  .record-payment:active span { background: var(--fill); }
  .options { display: flex; flex-wrap: wrap; gap: var(--space-1); margin-top: var(--space-2); border-top: 1px solid var(--separator); padding-top: var(--space-1); }
  .options button { flex: 1 1 auto; padding: var(--space-1) var(--space-2); font-size: .875rem; font-weight: 600; }
  @media (hover: hover) {
    .tenant-item button:hover { background: var(--fill); }
    .tenant-item .record-payment:hover { background: transparent; }
    .record-payment:hover span { text-decoration: underline; }
  }
</style>
