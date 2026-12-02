<script lang="ts">
  import { addMonthsKey, formatMonthKey, phpPeso } from "$lib/ui/format";
  import { computeMonthSummary, currentMonthKey, type EarningsPayment, type EarningsTenant } from "$lib/reports/earnings";
  import Icon from "$lib/ui/Icon.svelte";
  import ChevronLeft from "@lucide/svelte/icons/chevron-left";
  import ChevronRight from "@lucide/svelte/icons/chevron-right";
  import EarningsModal from "./EarningsModal.svelte";

  let {
    tenants,
    payments,
    month = $bindable(),
  }: {
    tenants: EarningsTenant[];
    payments: EarningsPayment[];
    month: string;
  } = $props();

  const summary = $derived(computeMonthSummary(tenants, payments, month));
  const isFutureMonth = $derived(month > currentMonthKey());
  const progress = $derived(
    summary.expected > 0
      ? Math.min(100, Math.round((summary.collected / summary.expected) * 100))
      : 0
  );
  const complete = $derived(summary.expected > 0 && summary.collected >= summary.expected);
  let breakdownOpen = $state(false);
</script>

<div class="card earnings-card">
  <div class="earnings-head">
    <div class="earnings-title-block">
      <p class="hero-label">Monthly earnings</p>
      <h2 class="earnings-title">{formatMonthKey(month)}</h2>
    </div>
    <div class="month-picker" role="group" aria-label="Select month">
      <button
        type="button"
        class="btn btn-small month-btn"
        aria-label="Previous month"
        onclick={() => (month = addMonthsKey(month, -1))}
      >
        <Icon icon={ChevronLeft} size={16} />
      </button>
      <button
        type="button"
        class="btn btn-small month-btn"
        aria-label="Next month"
        onclick={() => (month = addMonthsKey(month, 1))}
      >
        <Icon icon={ChevronRight} size={16} />
      </button>
    </div>
  </div>

  <p class="hero-label">Collected</p>
  <p class="hero-amount">{phpPeso(summary.collected)}</p>


  <div
    class="progress"
    role="img"
    aria-label={`${progress}% of expected earnings collected`}
  >
    <span class="progress-fill" class:complete style:width={`${progress}%`}></span>
  </div>

  <dl class="metrics">
    <div>
      <dt>Expected</dt>
      <dd>{phpPeso(summary.expected)}</dd>
    </div>
    <div>
      <dt>Pending</dt>
      <dd class:pending={summary.pending > 0}>{phpPeso(summary.pending)}</dd>
    </div>
    <div>
      <dt>Paid</dt>
      <dd>{summary.paidCount}<span>/{summary.rows.length}</span></dd>
    </div>
  </dl>

  {#if isFutureMonth}
    <p class="earnings-note">Projected — based on currently active tenants.</p>
  {/if}

  <button type="button" class="btn btn-quiet breakdown" onclick={() => (breakdownOpen = true)}>
    View breakdown

  </button>
</div>

{#if breakdownOpen}
  <EarningsModal summary={summary} month={month} onClose={() => (breakdownOpen = false)} />
{/if}

<style>
  .earnings-card {
    padding: var(--space-4);
  }

  .earnings-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-3);
    margin-bottom: var(--space-4);
  }

  .earnings-title-block {
    min-width: 0;
  }

  .earnings-title {
    margin: var(--space-1) 0 0;
    font-size: 1.15rem;
    font-weight: 700;
    letter-spacing: -0.025em;
    line-height: 1.2;

  }

  .month-picker {
    display: flex;
    align-items: center;
    gap: var(--space-1);
    flex-shrink: 0;
  }

  .month-btn {
    width: 40px;
    height: 40px;
    padding: 0;
    display: grid;
    place-items: center;
    border-radius: var(--radius-control);
    color: var(--label-2);
    background: var(--card-2);
  }

  .hero-label {
    margin: 0;
    font-size: 0.68rem;
    font-weight: 700;
    letter-spacing: 0.12em;
    text-transform: uppercase;
    color: var(--label-2);
  }

  .hero-amount {
    margin: var(--space-1) 0 0;
    font-size: 2.2rem;
    font-weight: 700;
    line-height: 1.05;
    letter-spacing: -0.045em;
    font-variant-numeric: tabular-nums;
    color: var(--label);
  }


  .progress {
    height: 6px;
    margin: var(--space-2) 0 var(--space-4);
    border-radius: var(--radius-pill);
    background: var(--fill);
    overflow: hidden;
  }

  .progress-fill {
    display: block;
    height: 100%;
    border-radius: inherit;
    background: var(--accent);
    transition: width 0.35s cubic-bezier(0.23, 1, 0.32, 1);
  }

  .progress-fill.complete {
    background: var(--green);
  }

  .metrics {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: var(--space-3);
    margin: 0;
    padding-top: var(--space-3);
    border-top: 1px solid var(--separator);
  }

  .metrics div {
    min-width: 0;
  }

  .metrics dt {
    font-size: 0.66rem;
    font-weight: 700;
    letter-spacing: 0.09em;
    text-transform: uppercase;
    color: var(--label-2);
  }

  .metrics dd {
    margin: var(--space-1) 0 0;
    font-size: 1rem;
    font-weight: 700;
    font-variant-numeric: tabular-nums;
    color: var(--label);
    overflow-wrap: anywhere;
  }

  /* Pending money is not necessarily late — red is reserved for overdue. */
  .metrics dd.pending {
    color: var(--amber-deep);
  }

  .metrics dd span {
    color: var(--label-2);
    font-weight: 600;
  }

  .earnings-note {
    margin: var(--space-3) 0 0;
    color: var(--label-2);
    font-size: 0.82rem;
    font-weight: 600;
  }

  .breakdown {
    width: 100%;
    margin-top: var(--space-3);
  }

  @media (max-width: 360px) {
    .hero-amount {
      font-size: 1.95rem;
    }
  }

  @media (prefers-reduced-motion: reduce) {
    .progress-fill {
      transition: none;
    }
  }
</style>
