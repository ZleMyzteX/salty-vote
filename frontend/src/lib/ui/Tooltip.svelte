<script lang="ts">
	import type { Snippet } from 'svelte';

	/** Explains its content on hover, keyboard focus and tap. The bubble is in the top layer, so no card clips it. */
	let { children, content, class: className = '' }: { children: Snippet; content: Snippet; class?: string } = $props();

	const id = $props.id();
	let trigger: HTMLButtonElement;
	let bubble: HTMLDivElement;
	let open = $state(false);

	function show() {
		if (open) return;
		bubble.showPopover();
		open = true;
		const anchor = trigger.getBoundingClientRect();
		const { width, height } = bubble.getBoundingClientRect();
		const left = anchor.left + anchor.width / 2 - width / 2;
		const above = anchor.top - height - 8;
		bubble.style.left = `${Math.max(8, Math.min(left, document.documentElement.clientWidth - width - 8))}px`;
		bubble.style.top = `${above >= 8 ? above : anchor.bottom + 8}px`;
	}

	function hide() {
		if (!open) return;
		bubble.hidePopover();
		open = false;
	}

	// Touch has no hover to end, so a tap elsewhere closes it
	function onWindowPointerDown(event: PointerEvent) {
		if (open && !trigger.contains(event.target as Node)) hide();
	}
</script>

<svelte:window
	onpointerdown={onWindowPointerDown}
	onscrollcapture={hide}
	onkeydown={(e) => e.key === 'Escape' && hide()}
/>

<button
	bind:this={trigger}
	type="button"
	aria-describedby={id}
	class="cursor-help rounded text-left {className}"
	onpointerenter={(e) => e.pointerType === 'mouse' && show()}
	onpointerleave={(e) => e.pointerType === 'mouse' && hide()}
	onfocus={() => trigger.matches(':focus-visible') && show()}
	onblur={hide}
	onclick={(e) => {
		e.stopPropagation();
		show();
	}}
>
	{@render children()}
</button>
<div
	bind:this={bubble}
	{id}
	popover="manual"
	role="tooltip"
	class="pointer-events-none fixed inset-auto m-0 w-max max-w-72 rounded-lg border border-line-strong bg-raised px-3 py-2 text-left text-xs leading-relaxed font-normal text-ink shadow-xl"
>
	{@render content()}
</div>
