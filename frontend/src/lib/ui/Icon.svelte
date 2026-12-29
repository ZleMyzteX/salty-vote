<script lang="ts" module>
	// 24px stroke paths; the only icon set of the app, so no emoji in the interface
	const PATHS = {
		alert: ['M12 9v4', 'M12 17h.01', 'M10.3 3.9 2.4 17.5A2 2 0 0 0 4.1 20.5h15.8a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0Z'],
		'arrow-left': ['M19 12H5', 'm12 19-7-7 7-7'],
		'arrow-right': ['M5 12h14', 'm12 5 7 7-7 7'],
		calendar: ['M5 5h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Z', 'M16 3v4', 'M8 3v4', 'M3 11h18'],
		car: ['M5 17H3v-5l2-5a2 2 0 0 1 2-1.5h10A2 2 0 0 1 19 7l2 5v5h-2', 'M9 17h6', 'M3 12h18', 'M7 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z', 'M17 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z'],
		chart: ['M4 20V10', 'M10 20V4', 'M16 20v-7', 'M22 20H2'],
		check: ['M5 12.5 10 17 19 7'],
		'chevron-down': ['m6 9 6 6 6-6'],
		'chevron-left': ['m15 18-6-6 6-6'],
		'chevron-right': ['m9 18 6-6-6-6'],
		'chevron-up': ['m18 15-6-6-6 6'],
		clock: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18Z', 'M12 7v5l3 2'],
		copy: ['M10 8h9a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2Z', 'M4 16a1 1 0 0 1-1-1V5a2 2 0 0 1 2-2h10a1 1 0 0 1 1 1'],
		edit: ['M4 20h4L19.5 8.5a2.1 2.1 0 0 0-3-3L5 17l-1 3Z', 'm14 8 3 3'],
		euro: ['M18 6.5A7 7 0 1 0 18 17.5', 'M4 10h9', 'M4 14h9'],
		expand: ['M9 4H4v5', 'M15 4h5v5', 'M9 20H4v-5', 'M15 20h5v-5'],
		external: ['M14 4h6v6', 'M20 4 11 13', 'M18 14v4a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4'],
		grip: ['M9 6h.01', 'M15 6h.01', 'M9 12h.01', 'M15 12h.01', 'M9 18h.01', 'M15 18h.01'],
		image: ['M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z', 'M9 11a1.5 1.5 0 1 0 0-3 1.5 1.5 0 0 0 0 3Z', 'm21 16-5-5L6 20'],
		info: ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18Z', 'M12 11v5', 'M12 8h.01'],
		map: ['m9 4-6 2.5v13L9 17l6 3 6-2.5v-13L15 7 9 4Z', 'M9 4v13', 'M15 7v13'],
		minus: ['M6 12h12'],
		pin: ['M12 21s7-6.2 7-11.5a7 7 0 1 0-14 0C5 14.8 12 21 12 21Z', 'M12 12a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5Z'],
		plane: ['M21 3 3 10.5l7 3.5 3.5 7L21 3Z', 'M10 14 21 3'],
		plus: ['M12 5v14', 'M5 12h14'],
		refresh: ['M20 11a8 8 0 0 0-14.3-4L3 9.5', 'M3 4v5.5h5.5', 'M4 13a8 8 0 0 0 14.3 4l2.7-2.5', 'M21 20v-5.5h-5.5'],
		star: ['m12 3.5 2.6 5.3 5.9.9-4.3 4.1 1 5.8-5.2-2.7-5.2 2.7 1-5.8-4.3-4.1 5.9-.9L12 3.5Z'],
		'to-bottom': ['M5 20h14', 'M12 4v11', 'm7 11 5 5 5-5'],
		'to-top': ['M5 4h14', 'M12 20V9', 'm7 13 5-5 5 5'],
		trash: ['M4 7h16', 'M9 7V4h6v3', 'M6 7l1 13h10l1-13', 'M10 11v5', 'M14 11v5'],
		trophy: ['M7 4h10v5a5 5 0 0 1-10 0V4Z', 'M7 6H4a3 3 0 0 0 3 4', 'M17 6h3a3 3 0 0 1-3 4', 'M12 14v3', 'M8 20h8', 'M10 17h4v3h-4z'],
		users: ['M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7Z', 'M3 20a6 6 0 0 1 12 0', 'M16 4.5a3.5 3.5 0 0 1 0 6', 'M18 14.5a6 6 0 0 1 3 5.5'],
		x: ['M6 6l12 12', 'M18 6 6 18']
	} as const;

	export type IconName = keyof typeof PATHS;
</script>

<script lang="ts">
	let { name, class: className = 'size-4' }: { name: IconName; class?: string } = $props();
</script>

<!-- Decorative: the text or aria-label next to it carries the meaning -->
<svg
	class="shrink-0 {className}"
	viewBox="0 0 24 24"
	fill="none"
	stroke="currentColor"
	stroke-width={name === 'grip' ? 3 : 1.8}
	stroke-linecap="round"
	stroke-linejoin="round"
	aria-hidden="true"
>
	{#each PATHS[name] as d}<path {d} />{/each}
</svg>
