<script lang="ts">
  import { page } from "$app/state";

  let { children } = $props();

  const onBilling = $derived(page.url.pathname.startsWith("/amenities/billing"));
</script>

<div class="amenities-tabs">
  <nav class="segmented" aria-label="Amenities">
    <a
      href="/amenities/billing"
      class:active={onBilling}
      aria-current={onBilling ? "page" : undefined}
    >
      Billing
    </a>
    <a
      href="/amenities/payments"
      class:active={!onBilling}
      aria-current={!onBilling ? "page" : undefined}
    >
      Payments
    </a>
  </nav>
</div>

{@render children()}

<style>
  .amenities-tabs {
    max-width: var(--page-width);
    margin: 0 auto;
    padding: calc(24px + env(safe-area-inset-top, 0px)) 16px 0;
    box-sizing: border-box;
  }
  /* The tabs already provide the safe-area inset and the gap to the header. */
  .amenities-tabs + :global(main) {
    padding-top: 0;
  }
</style>
