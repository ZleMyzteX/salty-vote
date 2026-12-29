<script lang="ts">
	import 'leaflet/dist/leaflet.css';
	import { onDestroy, onMount } from 'svelte';
	import type { DivIcon, Map as LeafletMap, LayerGroup, Marker, Polyline } from 'leaflet';
	import type { TravelOriginDto } from '../../generated/models';
	import type { MapMarker } from './markers';
	import { SELECTED_COLOUR } from './travel';

	export let markers: MapMarker[] = [];
	export let origin: TravelOriginDto | null = null;
	export let selectedId: number | null = null;
	// Clicking the map picks a point (location editor)
	export let onPick: ((latitude: number, longitude: number) => void) | null = null;
	export let onSelect: ((id: number) => void) | null = null;
	export let height = '50vh';
	// false: the page shows the selected option itself, so dots open no popup
	export let popups = true;
	export let ariaLabel = 'Map of the listings';
	// false: fit to the points only once, so the view stays put while a pin is being placed
	export let refit = true;

	const TILE_URL = import.meta.env.VITE_MAP_TILE_URL || 'https://tile.openstreetmap.org/{z}/{x}/{y}.png';

	let container: HTMLDivElement;
	let L: typeof import('leaflet') | null = null;
	let map: LeafletMap | null = null;
	let markerLayer: LayerGroup | null = null;
	let originLayer: Marker | null = null;
	let line: Polyline | null = null;
	let hoveredId: number | null = null;
	let fittedKey = '';
	let resizeObserver: ResizeObserver | null = null;

	onMount(async () => {
		const module = await import('leaflet');
		L = ((module as unknown as { default?: typeof import('leaflet') }).default ?? module) as typeof import('leaflet');
		map = L.map(container, { worldCopyJump: true }).setView([48.2, 16.37], 5);
		L.tileLayer(TILE_URL, {
			maxZoom: 18,
			attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
		}).addTo(map);
		markerLayer = L.layerGroup().addTo(map);
		map.on('click', (e) => {
			onPick?.(e.latlng.lat, e.latlng.wrap().lng);
		});
		// Leaflet only notices window resizes, not the layout changing around the map
		resizeObserver = new ResizeObserver(() => map?.invalidateSize());
		resizeObserver.observe(container);
	});

	onDestroy(() => {
		resizeObserver?.disconnect();
		map?.remove();
		map = null;
	});

	// Layers are kept per marker id and updated in place: removing a layer would close its open popup
	let layers = new Map<number, Marker>();
	// What each icon currently shows: replacing an icon under the pointer restarts the hover, so only on change
	const iconKeys = new Map<number, string>();
	// The latest data per id, read by the popups when they open
	const latest = new Map<number, MapMarker>();
	$: if (map) renderOrigin(origin);
	$: if (map) render(markers);
	$: if (map) highlight(markers, selectedId, hoveredId, layers);
	$: if (map) fitOnce(markers, origin);
	$: if (container) container.style.cursor = onPick ? 'crosshair' : '';

	function renderOrigin(origin: TravelOriginDto | null) {
		if (!L || !markerLayer) return;
		originLayer?.remove();
		originLayer = null;
		if (!origin) return;
		originLayer = L.marker([origin.latitude, origin.longitude], {
			icon: L.divIcon({
				className: '',
				// Square, so it is not mistaken for a listing
				html: '<div style="box-sizing:border-box;width:18px;height:18px;border-radius:4px;border:5px solid var(--color-ink);background:var(--color-canvas);box-shadow:0 0 0 2px var(--color-canvas)"></div>',
				iconSize: [18, 18],
				iconAnchor: [9, 9]
			}),
			title: origin.name,
			keyboard: false
		})
			.bindTooltip(`Start: ${origin.name}`)
			.addTo(markerLayer);
	}

	function render(markers: MapMarker[]) {
		if (!L || !markerLayer) return;
		const ids = new Set(markers.map((m) => m.id));
		for (const [id, layer] of layers) {
			if (!ids.has(id)) {
				layer.remove();
				layers.delete(id);
				latest.delete(id);
				iconKeys.delete(id);
			}
		}

		for (const marker of markers) {
			const id = marker.id;
			latest.set(id, marker);
			const existing = layers.get(id);
			if (existing) {
				existing.setLatLng([marker.latitude, marker.longitude]);
				existing.setTooltipContent(marker.label);
				if (existing.isPopupOpen()) existing.getPopup()?.update();
				continue;
			}
			// The icon is set by highlight()
			const layer = L.marker([marker.latitude, marker.longitude])
				.bindTooltip(marker.label)
				.on('click', () => onSelect?.(id))
				.on('mouseover', () => (hoveredId = id))
				.on('mouseout', () => (hoveredId = null))
				.addTo(markerLayer);
			if (popups) layer.bindPopup(() => popupContent(latest.get(id)!), { maxWidth: 260 });
			layers.set(id, layer);
		}

		layers = layers;
	}

	function highlight(
		markers: MapMarker[],
		selectedId: number | null,
		hoveredId: number | null,
		layers: Map<number, Marker>
	) {
		for (const marker of markers) {
			const layer = layers.get(marker.id);
			if (!layer) continue;
			const selected = marker.id === selectedId;
			const key = `${selected}|${marker.colour}|${marker.badge ?? ''}`;
			if (iconKeys.get(marker.id) === key) continue;
			iconKeys.set(marker.id, key);
			layer.setIcon(dotIcon(marker, selected));
			layer.setZIndexOffset(selected ? 1000 : 0);
		}
		drawLine(markers.find((m) => m.id === (hoveredId ?? selectedId)), origin);
	}

	function dotIcon(marker: MapMarker, selected: boolean): DivIcon {
		const size = (marker.badge ? 22 : 16) + (selected ? 8 : 0);
		const dot = document.createElement('div');
		dot.textContent = marker.badge ?? '';
		dot.style.cssText = `box-sizing:border-box;width:${size}px;height:${size}px;border-radius:50%;display:flex;align-items:center;justify-content:center;font-weight:700;font-size:${selected ? 13 : 11}px;color:var(--color-canvas)`;
		dot.style.background = selected ? SELECTED_COLOUR : marker.colour;
		dot.style.border = selected ? '3px solid var(--color-ink)' : '1.5px solid var(--color-canvas)';
		if (selected) dot.style.boxShadow = '0 0 0 2px var(--color-canvas)';
		return L!.divIcon({
			className: '',
			html: dot,
			iconSize: [size, size],
			iconAnchor: [size / 2, size / 2],
			popupAnchor: [0, -size / 2],
			tooltipAnchor: [size / 2, 0]
		});
	}

	function drawLine(target: MapMarker | undefined, origin: TravelOriginDto | null) {
		line?.remove();
		line = null;
		if (!L || !map || !target || !origin) return;
		line = L.polyline(
			[
				[origin.latitude, origin.longitude],
				[target.latitude, target.longitude]
			],
			{ color: 'var(--color-canvas)', weight: 2, dashArray: '6 6', interactive: false }
		).addTo(map);
	}

	// Refit only when the set of points changes, not on every selection
	function fitOnce(markers: MapMarker[], origin: TravelOriginDto | null) {
		if (!L || !map) return;
		const points: [number, number][] = markers.map((m) => [m.latitude, m.longitude]);
		if (origin) points.push([origin.latitude, origin.longitude]);
		const key = points.map((p) => p.join(',')).join(';');
		if (key === fittedKey || points.length === 0 || (!refit && fittedKey)) return;
		fittedKey = key;
		if (points.length === 1) {
			map.setView(points[0], 9);
		} else {
			map.fitBounds(L.latLngBounds(points), { padding: [30, 30], maxZoom: 11 });
		}
	}

	// Labels come from users: built with textContent, never as HTML
	function popupContent(marker: MapMarker): HTMLElement {
		const root = document.createElement('div');
		root.className = 'popup';
		if (marker.popup.pictureUrl) {
			const img = document.createElement('img');
			img.src = marker.popup.pictureUrl;
			img.alt = '';
			img.onerror = () => img.remove();
			root.append(img);
		}
		const title = document.createElement('strong');
		title.textContent = marker.label;
		root.append(title);
		for (const text of marker.popup.lines) {
			const line = document.createElement('div');
			line.textContent = text;
			root.append(line);
		}
		if (marker.popup.link) {
			const link = document.createElement('a');
			link.href = marker.popup.link.href;
			link.target = '_blank';
			link.rel = 'noopener noreferrer';
			link.textContent = marker.popup.link.text;
			root.append(link);
		}
		return root;
	}
</script>

<div
	bind:this={container}
	role="region"
	aria-label={ariaLabel}
	class="listing-map isolate w-full overflow-hidden rounded-xl border border-line"
	style="height: {height}; min-height: 240px;"
></div>

<style>
	/* Leaflet brings its own white boxes and blue links; these selectors have to outweigh its stylesheet */
	.listing-map:global(.leaflet-container) {
		background: var(--color-raised);
		font: inherit;
		font-size: 0.875rem;
	}
	.listing-map :global(a.leaflet-control-zoom-in),
	.listing-map :global(a.leaflet-control-zoom-out),
	.listing-map :global(.leaflet-popup-content-wrapper),
	.listing-map :global(.leaflet-popup-tip),
	.listing-map :global(.leaflet-tooltip) {
		border-color: var(--color-line-strong);
		background: var(--color-surface);
		color: var(--color-ink);
	}
	.listing-map :global(.leaflet-popup-content-wrapper),
	.listing-map :global(.leaflet-tooltip) {
		border: 1px solid var(--color-line-strong);
		border-radius: 0.75rem;
	}
	.listing-map :global(.leaflet-tooltip) {
		border-radius: 0.5rem;
		font-size: 0.75rem;
	}
	.listing-map :global(.leaflet-tooltip-left::before) {
		border-left-color: var(--color-line-strong);
	}
	.listing-map :global(.leaflet-tooltip-right::before) {
		border-right-color: var(--color-line-strong);
	}
	.listing-map :global(.leaflet-popup-content) {
		margin: 0.75rem;
		font-size: 0.875rem;
		line-height: 1.5;
	}
	.listing-map :global(.leaflet-popup-close-button) {
		z-index: 1;
		top: 0.25rem;
		right: 0.25rem;
		width: 2rem;
		height: 2rem;
		border-radius: 9999px;
		background: var(--color-surface);
		color: var(--color-ink);
		line-height: 2rem;
	}
	.listing-map :global(.popup) {
		min-width: 11rem;
		color: var(--color-muted);
	}
	.listing-map :global(.popup img) {
		width: 100%;
		height: 7rem;
		margin-bottom: 0.5rem;
		border-radius: 0.5rem;
		object-fit: cover;
	}
	.listing-map :global(.popup strong) {
		display: block;
		padding-right: 1.5rem;
		color: var(--color-ink);
		font-family: var(--font-display);
		font-size: 1rem;
		line-height: 1.25;
	}
	.listing-map :global(.popup img + strong) {
		padding-right: 0;
	}
	.listing-map :global(.popup a) {
		display: inline-block;
		padding-top: 0.5rem;
		color: var(--color-accent);
		font-weight: 500;
	}
	.listing-map :global(.leaflet-control-attribution) {
		background: var(--color-surface);
		color: var(--color-muted);
		font-size: 0.75rem;
	}
	.listing-map :global(.leaflet-control-attribution a) {
		color: var(--color-ink);
	}
	@media (pointer: coarse) {
		.listing-map :global(.leaflet-bar a.leaflet-control-zoom-in),
		.listing-map :global(.leaflet-bar a.leaflet-control-zoom-out) {
			width: 2.75rem;
			height: 2.75rem;
			line-height: 2.75rem;
		}
	}
</style>
