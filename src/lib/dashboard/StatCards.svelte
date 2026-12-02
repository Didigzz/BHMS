<script lang="ts">
  let {
    roomCount,
    tenantCount,
    occupiedCount,
  }: {
    roomCount: number;
    tenantCount: number;
    occupiedCount: number;
  } = $props();
</script>

<dl class="card stats-card" aria-label="Portfolio summary">
  <div>
    <dt>Rooms</dt>
    <dd>{roomCount}</dd>
  </div>
  <div>
    <dt>Tenants</dt>
    <dd>{tenantCount}</dd>
  </div>
  <div>
    <dt>Occupied</dt>
    <dd>{occupiedCount}</dd>
  </div>
</dl>

<style>
  .stats-card {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: var(--space-3);
    padding: var(--space-4);
    margin-top: 0;
  }

  dt {
    color: var(--label-2);
    font-size: 0.66rem;
    font-weight: 700;
    letter-spacing: 0.09em;
    text-transform: uppercase;
  }

  dd {
    margin: var(--space-1) 0 0;
    font-size: 1.65rem;
    font-weight: 700;
    line-height: 1.1;
    letter-spacing: -0.035em;
    font-variant-numeric: tabular-nums;
  }
</style>
