<script lang="ts">
	/** The number is always written next to it, so the bar itself is decoration for screen readers. */
	let { percent, class: className = 'h-2' }: { percent: number; class?: string } = $props();
</script>

<div class="overflow-hidden rounded-r bg-line {className}" aria-hidden="true">
	<div class="h-full rounded-r bg-accent" style="width: {Math.min(100, Math.max(0, percent))}%"></div>
</div>
