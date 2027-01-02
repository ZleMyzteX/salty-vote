<script lang="ts">
	import { firstPicture, shrinkPicture, type PictureDraft, type SavedPicture } from '$lib/coverPicture';
	import Icon from '$lib/ui/Icon.svelte';

	/** Chooses, pastes or removes an option's own cover picture. Nothing is sent before the form is saved. */
	let {
		draft = $bindable(),
		saved = null,
		disabled = false
	}: { draft: PictureDraft; saved?: SavedPicture | null; disabled?: boolean } = $props();

	let input: HTMLInputElement;
	let reading = $state(false);
	let message = $state('');
	let draftUrl = $state<string | null>(null);

	$effect(() => {
		if (draft.kind !== 'set') return;
		const url = URL.createObjectURL(draft.picture);
		draftUrl = url;
		return () => {
			draftUrl = null;
			URL.revokeObjectURL(url);
		};
	});

	// A removed upload uncovers the fetched picture, whose address is only known after saving
	const shown = $derived(draft.kind === 'set' ? draftUrl : draft.kind === 'keep' ? (saved?.url ?? null) : null);

	async function use(file: Blob) {
		reading = true;
		message = '';
		try {
			draft = { kind: 'set', picture: await shrinkPicture(file) };
		} catch {
			message = 'This file cannot be read as a picture.';
		} finally {
			reading = false;
		}
	}

	function onChosen() {
		const file = input.files?.[0];
		// So that choosing the same file again counts as a change
		input.value = '';
		if (file) use(file);
	}

	function onPaste(event: ClipboardEvent) {
		const file = firstPicture(event.clipboardData?.files ?? []);
		if (!file || disabled) return;
		event.preventDefault();
		use(file);
	}

	async function paste() {
		message = '';
		let items: ClipboardItems;
		try {
			items = await navigator.clipboard.read();
		} catch {
			// Not supported or not allowed. The focus is on the button, so the shortcut reaches onPaste
			message = 'The browser does not allow this. Press Ctrl+V or ⌘V instead.';
			return;
		}
		for (const item of items) {
			const type = item.types.find((it) => it.startsWith('image/'));
			if (type) return use(await item.getType(type));
		}
		message = 'There is no picture in the clipboard. Copy the picture itself, not its link.';
	}

	function change(next: PictureDraft) {
		message = '';
		draft = next;
	}
</script>

<div onpaste={onPaste} role="group" aria-label="Cover picture">
	<div class="flex flex-wrap items-center gap-4">
		<div class="h-24 w-36 shrink-0 overflow-hidden rounded-xl bg-raised">
			{#if shown}
				<img src={shown} alt="Cover" class="size-full object-cover" />
			{:else}
				<span class="flex size-full items-center justify-center text-faint"><Icon name="image" class="size-6" /></span>
			{/if}
		</div>
		<div class="flex flex-wrap gap-2">
			<input bind:this={input} type="file" accept="image/*" onchange={onChosen} class="hidden" aria-label="Cover picture file" />
			<button type="button" onclick={() => input.click()} disabled={disabled || reading} class="btn btn-secondary">
				Choose picture
			</button>
			<button type="button" onclick={paste} disabled={disabled || reading} class="btn btn-secondary">Paste picture</button>
			{#if draft.kind !== 'keep'}
				<button type="button" onclick={() => change({ kind: 'keep' })} {disabled} class="btn btn-quiet">Undo</button>
			{:else if saved?.own}
				<button type="button" onclick={() => change({ kind: 'remove' })} {disabled} class="btn btn-quiet">Remove</button>
			{/if}
		</div>
	</div>
	<p aria-live="polite" class="mt-2 text-sm text-muted">
		{#if reading}
			Reading the picture…
		{:else if message}
			{message}
		{:else if draft.kind === 'remove'}
			Your picture will be removed when you save. The one from the listing is used if there is one.
		{:else if draft.kind === 'set'}
			Will be uploaded when you save.
		{:else if saved && !saved.own}
			This picture is from the listing. Your own would replace it.
		{:else if !saved}
			Optional. Helps when the picture of the listing cannot be fetched, as with Booking.com.
		{/if}
	</p>
</div>
