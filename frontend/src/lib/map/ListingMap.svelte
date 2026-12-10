<script lang="ts">
	import 'leaflet/dist/leaflet.css';
	import { onDestroy, onMount } from 'svelte';
	import type { CircleMarker, Map as LeafletMap, LayerGroup, Marker, Polyline } from 'leaflet';
	import type { TravelOriginDto } from '../../generated/models';
	import type { MapMarker } from './markers';

	export let markers: MapMarker[] = [];
	export let origin: TravelOriginDto | null = null;
	export let selectedId: number | null = null;
	// Clicking the map picks a point (location editor)
	export let onPick: ((latitude: number, longitude: number) => void) | null = null;
	export let onSelect: ((id: number) => void) | null = null;
	export let height = '50vh';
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
	});

	onDestroy(() => {
		map?.remove();
		map = null;
	});

	// Layers are kept per marker id and updated in place: removing a layer would close its open popup
	let layers = new Map<number, CircleMarker>();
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
				html: '<div style="font-size:22px;line-height:22px;filter:drop-shadow(0 1px 2px #000)">🏠</div>',
				iconSize: [22, 22],
				iconAnchor: [11, 11]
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
			}
		}

		for (const marker of markers) {
			const id = marker.id;
			latest.set(id, marker);
			const existing = layers.get(id);
			if (existing) {
				existing.setLatLng([marker.latitude, marker.longitude]);
				existing.setStyle({ fillColor: marker.colour });
				existing.setTooltipContent(marker.label);
				if (existing.isPopupOpen()) existing.getPopup()?.update();
				continue;
			}
			const layer = L.circleMarker([marker.latitude, marker.longitude], {
				radius: 8,
				color: '#111827',
				weight: 1.5,
				fillColor: marker.colour,
				fillOpacity: 0.9
			})
				.bindTooltip(marker.label)
				.bindPopup(() => popupContent(latest.get(id)!), { maxWidth: 260 })
				.on('click', () => onSelect?.(id))
				.on('mouseover', () => (hoveredId = id))
				.on('mouseout', () => (hoveredId = null))
				.addTo(markerLayer);
			layers.set(id, layer);
		}

		layers = layers;
	}

	function highlight(
		markers: MapMarker[],
		selectedId: number | null,
		hoveredId: number | null,
		layers: Map<number, CircleMarker>
	) {
		for (const [id, layer] of layers) {
			const selected = id === selectedId;
			layer.setRadius(selected ? 11 : 8);
			layer.setStyle({ color: selected ? '#ffffff' : '#111827', weight: selected ? 3 : 1.5 });
			if (selected) layer.bringToFront();
		}
		drawLine(markers.find((m) => m.id === (hoveredId ?? selectedId)), origin);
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
			{ color: '#60a5fa', weight: 2, dashArray: '6 6', interactive: false }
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
		root.style.minWidth = '180px';
		if (marker.popup.pictureUrl) {
			const img = document.createElement('img');
			img.src = marker.popup.pictureUrl;
			img.alt = '';
			img.style.cssText = 'width:100%;height:110px;object-fit:cover;border-radius:6px;margin-bottom:6px';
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
	class="w-full overflow-hidden rounded-xl border-2 border-gray-700"
	style="height: {height}; min-height: 240px;"
></div>
