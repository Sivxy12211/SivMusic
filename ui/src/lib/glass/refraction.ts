// Liquid Glass refraction for [data-refract] chrome controls.
//
// Blur alone cannot bend the backdrop, so each marked element gets a generated SVG
// displacement filter: neutral in the middle, pulling the backdrop inward across a rim
// band shaped by the element's real border-radius. It runs as a Chromium backdrop filter,
// which WebView2 supports; engines without url() backdrop filters (and anyone asking for
// reduced transparency) keep the CSS blur or opaque fallback instead.
//
// Owned by +layout: refreshRefraction() on mount, disposeRefraction() on teardown.

type RefractionState = { id: string; key: string };
type UserAgentBrand = { brand: string };
type NavigatorWithUAData = Navigator & { userAgentData?: { brands?: UserAgentBrand[] } };

const SVG_NS = 'http://www.w3.org/2000/svg';
const FILTER_PREFIX = 'lg-refract-';
const REDUCED_TRANSPARENCY = '(prefers-reduced-transparency: reduce)';
// Roughly the pixel budget of one rail-sized displacement map. Larger controls get a
// proportionally smaller map, stretched back over the element by feImage.
const MAX_MAP_PIXELS = 200_000;
const RESIZE_DEBOUNCE_MS = 110;
const REFRESH_DEBOUNCE_MS = 100;

let nextFilterId = 0;
let host: SVGSVGElement | null = null;
let defs: SVGDefsElement | null = null;
let resizeObserver: ResizeObserver | null = null;
let resizeTimer: number | null = null;
let refreshTimer: number | null = null;
let htmlObserver: MutationObserver | null = null;
let transparencyQuery: MediaQueryList | null = null;
let started = false;
const states = new Map<HTMLElement, RefractionState>();
const resized = new Set<HTMLElement>();

function clamp(value: number, min: number, max: number): number {
	return Math.max(min, Math.min(max, value));
}

function isChromium(): boolean {
	const brands = (navigator as NavigatorWithUAData).userAgentData?.brands;
	if (brands?.some((brand) => /Chromium/.test(brand.brand))) return true;
	const ua = navigator.userAgent;
	return /Chrome\/\d+/.test(ua) && !/Firefox|FxiOS|EdgiOS|CriOS/.test(ua);
}

function canRefract(): boolean {
	if (!isChromium()) return false;
	if (typeof CSS === 'undefined' || !CSS.supports('backdrop-filter', 'url(#a)')) return false;
	return !window.matchMedia(REDUCED_TRANSPARENCY).matches && !document.documentElement.hasAttribute('data-rt');
}

function svgEl<K extends keyof SVGElementTagNameMap>(tag: K): SVGElementTagNameMap[K] {
	return document.createElementNS(SVG_NS, tag);
}

function ensureDefs(): SVGDefsElement | null {
	if (host?.isConnected && defs) return defs;
	if (!document.body) return null;
	const svg = svgEl('svg');
	svg.setAttribute('aria-hidden', 'true');
	svg.setAttribute('width', '0');
	svg.setAttribute('height', '0');
	svg.style.cssText = 'position:absolute;width:0;height:0;overflow:hidden;pointer-events:none';
	const nextDefs = svgEl('defs');
	svg.appendChild(nextDefs);
	document.body.appendChild(svg);
	host = svg;
	defs = nextDefs;
	return nextDefs;
}

/* Signed distance from a point to a rounded rectangle centred at 0,0 (negative inside),
   plus the outward normal at that point. */
function roundedRectField(
	x: number,
	y: number,
	hw: number,
	hh: number,
	r: number
): { d: number; nx: number; ny: number } {
	const qx = Math.abs(x) - (hw - r);
	const qy = Math.abs(y) - (hh - r);
	const sx = x < 0 ? -1 : 1;
	const sy = y < 0 ? -1 : 1;
	if (qx > 0 && qy > 0) {
		const len = Math.hypot(qx, qy) || 1;
		return { d: len - r, nx: (qx / len) * sx, ny: (qy / len) * sy };
	}
	if (qx > qy) return { d: qx - r, nx: sx, ny: 0 };
	return { d: qy - r, nx: 0, ny: sy };
}

/* Draw the displacement map: red = x shift, green = y shift, 128 = no shift. */
function buildMap(w: number, h: number, radius: number, bezel: number, magnify: number): string | null {
	const ratio = Math.min(1, Math.sqrt(MAX_MAP_PIXELS / (w * h)));
	const mw = Math.max(1, Math.round(w * ratio));
	const mh = Math.max(1, Math.round(h * ratio));
	const canvas = document.createElement('canvas');
	canvas.width = mw;
	canvas.height = mh;
	const ctx = canvas.getContext('2d');
	if (!ctx) return null;
	const img = ctx.createImageData(mw, mh);
	const data = img.data;
	const hw = w / 2;
	const hh = h / 2;
	const stepX = w / mw;
	const stepY = h / mh;
	const maxMagnify = Math.max(1e-6, magnify);
	for (let py = 0; py < mh; py++) {
		const y = (py + 0.5) * stepY - hh;
		for (let px = 0; px < mw; px++) {
			const x = (px + 0.5) * stepX - hw;
			const f = roundedRectField(x, y, hw, hh, radius);
			const inside = -f.d;
			let vx = 0;
			let vy = 0;
			if (inside < bezel && inside > -1) {
				const t = 1 - Math.max(0, inside) / bezel;
				const m = Math.pow(t * t * (3 - 2 * t), 1.6);
				vx = -f.nx * m;
				vy = -f.ny * m;
			}
			if (magnify > 0) {
				vx -= (x / hw) * (magnify / maxMagnify) * 0.25;
				vy -= (y / hh) * (magnify / maxMagnify) * 0.25;
			}
			const i = (py * mw + px) * 4;
			data[i] = Math.round(128 + clamp(vx, -1, 1) * 127);
			data[i + 1] = Math.round(128 + clamp(vy, -1, 1) * 127);
			data[i + 2] = 128;
			data[i + 3] = 255;
		}
	}
	ctx.putImageData(img, 0, 0);
	return canvas.toDataURL('image/png');
}

function readNumber(el: HTMLElement, name: string, fallback: number): number {
	const value = parseFloat(el.getAttribute(name) ?? '');
	return Number.isFinite(value) ? value : fallback;
}

// Theme tokens hold the lens defaults: changing the theme restyles the bend without a rebuild.
function readToken(cs: CSSStyleDeclaration, name: string, fallback: number): number {
	const value = parseFloat(cs.getPropertyValue(name));
	return Number.isFinite(value) ? value : fallback;
}

function appendNode(
	filter: SVGFilterElement,
	tag: 'feImage' | 'feGaussianBlur' | 'feDisplacementMap' | 'feColorMatrix' | 'feComposite',
	attrs: Record<string, string | number>
): void {
	const node = svgEl(tag);
	for (const [name, value] of Object.entries(attrs)) node.setAttribute(name, String(value));
	filter.appendChild(node);
}

function apply(el: HTMLElement): boolean {
	const rect = el.getBoundingClientRect();
	const w = Math.round(rect.width);
	const h = Math.round(rect.height);
	if (w < 8 || h < 8) return false;

	const cs = getComputedStyle(el);
	const radius = Math.min(parseFloat(cs.borderTopLeftRadius) || 0, w / 2, h / 2);
	const strength = clamp(readNumber(el, 'data-refract', 1), 0, 2);
	// Rim band: defaults come from the theme token (about half the corner radius),
	// capped so the middle stays undistorted.
	const defaultBezel = Math.max(8, Math.min(20, radius * 0.5 || 12));
	const tokenBezel = readToken(cs, '--lg-refract-bezel', defaultBezel);
	const bezel = Math.min(Math.max(0, readNumber(el, 'data-refract-bezel', tokenBezel)), Math.min(w, h) * 0.32);
	// Regular glass bends a strongly blurred picture; clear glass bends a sharp one, where
	// letterforms visibly curve at the rim.
	const isClear = el.classList.contains('lg-glass-clear') || el.classList.contains('glass-clear');
	const blur = Math.max(0, readNumber(el, 'data-refract-blur', readToken(cs, '--lg-refract-blur', isClear ? 0.5 : 7)));
	const dispersion = clamp(
		readNumber(el, 'data-refract-dispersion', readToken(cs, '--lg-refract-dispersion', 0.06)),
		0,
		0.2
	);
	const magnify = Math.max(0, readNumber(el, 'data-refract-magnify', readToken(cs, '--lg-refract-magnify', 0.35)));
	const saturate = clamp(readToken(cs, '--lg-saturate', isClear ? 165 : 160), 100, 250);
	const brightness = clamp(readToken(cs, '--lg-brightness', 1), 0.8, 1.3);
	const scale = Math.round(bezel * 1.2 * strength);

	const key = [w, h, radius, bezel, scale, blur, magnify, dispersion, saturate, brightness].join('|');
	const previous = states.get(el);
	if (previous && previous.key === key && document.getElementById(previous.id) && el.classList.contains('is-refracting')) {
		return true;
	}

	const map = buildMap(w, h, radius, bezel, magnify);
	if (!map) return false;
	const target = ensureDefs();
	if (!target) return false;

	const id = previous ? previous.id : FILTER_PREFIX + ++nextFilterId;
	document.getElementById(id)?.remove();

	const filter = svgEl('filter');
	filter.setAttribute('id', id);
	filter.setAttribute('x', '0');
	filter.setAttribute('y', '0');
	filter.setAttribute('width', String(w));
	filter.setAttribute('height', String(h));
	filter.setAttribute('filterUnits', 'userSpaceOnUse');
	filter.setAttribute('color-interpolation-filters', 'sRGB');

	appendNode(filter, 'feImage', {
		href: map,
		x: 0,
		y: 0,
		width: w,
		height: h,
		preserveAspectRatio: 'none',
		result: 'raw'
	});
	// Soften the map slightly so the pull changes smoothly where the outline curves
	// (capsule ends, corners) instead of pinching into a dark knot.
	appendNode(filter, 'feGaussianBlur', {
		in: 'raw',
		stdDeviation: Math.max(1.5, bezel * 0.25).toFixed(1),
		result: 'map'
	});

	if (dispersion > 0) {
		// Red, green and blue bend by slightly different amounts, then add back up: a
		// faint colour fringe at the rim, the way a real lens separates channels.
		const channels: Array<{ c: string; s: number; m: string }> = [
			{ c: 'r', s: scale, m: '1 0 0 0 0  0 0 0 0 0  0 0 0 0 0  0 0 0 1 0' },
			{ c: 'g', s: scale * (1 - dispersion), m: '0 0 0 0 0  0 1 0 0 0  0 0 0 0 0  0 0 0 1 0' },
			{ c: 'b', s: scale * (1 - 2 * dispersion), m: '0 0 0 0 0  0 0 0 0 0  0 0 1 0 0  0 0 0 1 0' }
		];
		for (const ch of channels) {
			appendNode(filter, 'feDisplacementMap', {
				in: 'SourceGraphic',
				in2: 'map',
				scale: ch.s.toFixed(2),
				xChannelSelector: 'R',
				yChannelSelector: 'G',
				result: 'd' + ch.c
			});
			appendNode(filter, 'feColorMatrix', {
				in: 'd' + ch.c,
				type: 'matrix',
				values: ch.m,
				result: ch.c
			});
		}
		appendNode(filter, 'feComposite', {
			in: 'r',
			in2: 'g',
			operator: 'arithmetic',
			k1: 0,
			k2: 1,
			k3: 1,
			k4: 0,
			result: 'rg'
		});
		appendNode(filter, 'feComposite', { in: 'rg', in2: 'b', operator: 'arithmetic', k1: 0, k2: 1, k3: 1, k4: 0 });
	} else {
		appendNode(filter, 'feDisplacementMap', {
			in: 'SourceGraphic',
			in2: 'map',
			scale,
			xChannelSelector: 'R',
			yChannelSelector: 'G'
		});
	}
	target.appendChild(filter);

	const value = `url(#${id}) blur(${blur}px) saturate(${saturate}%) brightness(${brightness})`;
	el.style.setProperty('backdrop-filter', value);
	el.style.setProperty('-webkit-backdrop-filter', value);
	el.classList.add('is-refracting');
	states.set(el, { id, key });
	return true;
}

function remove(el: HTMLElement): void {
	const state = states.get(el);
	if (state) {
		document.getElementById(state.id)?.remove();
		states.delete(el);
	}
	el.style.removeProperty('backdrop-filter');
	el.style.removeProperty('-webkit-backdrop-filter');
	el.classList.remove('is-refracting');
}

function reconcile(el: HTMLElement): void {
	if (!el.isConnected || !el.matches('[data-refract]') || !canRefract()) {
		remove(el);
		resizeObserver?.unobserve(el);
		return;
	}
	if (!apply(el)) remove(el);
}

function scheduleApply(el: HTMLElement): void {
	resized.add(el);
	if (resizeTimer !== null) return;
	resizeTimer = window.setTimeout(() => {
		resizeTimer = null;
		const batch = [...resized];
		resized.clear();
		for (const el of batch) reconcile(el);
	}, RESIZE_DEBOUNCE_MS);
}

function scan(): void {
	const usable = canRefract();
	const active = new Set<HTMLElement>();
	for (const el of document.querySelectorAll<HTMLElement>('[data-refract]')) {
		active.add(el);
		if (!usable) {
			remove(el);
			resizeObserver?.unobserve(el);
			continue;
		}
		resizeObserver?.observe(el);
		if (!apply(el)) remove(el);
	}
	for (const el of [...states.keys()]) {
		if (active.has(el)) continue;
		remove(el);
		resizeObserver?.unobserve(el);
	}
}

function scheduleRefresh(): void {
	if (refreshTimer !== null) return;
	refreshTimer = window.setTimeout(() => {
		refreshTimer = null;
		scan();
	}, REFRESH_DEBOUNCE_MS);
}

function start(): void {
	if (started) return;
	started = true;
	if (typeof ResizeObserver === 'function') {
		resizeObserver = new ResizeObserver((entries) => {
			for (const entry of entries) {
				if (entry.target instanceof HTMLElement) scheduleApply(entry.target);
			}
		});
	}
	// Theme, mode and reduced-transparency changes all land as attributes on <html>.
	htmlObserver = new MutationObserver(scheduleRefresh);
	htmlObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['class', 'data-rt'] });
	transparencyQuery = window.matchMedia(REDUCED_TRANSPARENCY);
	transparencyQuery.addEventListener('change', scheduleRefresh);
	// Web fonts can change control sizes after first layout.
	void document.fonts?.ready.then(() => {
		if (started) scheduleRefresh();
	});
}

/** Scan and apply refraction to every [data-refract] element; safe to call repeatedly. */
export function refreshRefraction(): void {
	if (typeof window === 'undefined' || typeof document === 'undefined') return;
	start();
	scan();
}

/** Remove every generated filter/listener; the shell calls this when it unmounts. */
export function disposeRefraction(): void {
	if (typeof window === 'undefined') return;
	for (const el of [...states.keys()]) remove(el);
	resized.clear();
	if (resizeTimer !== null) {
		window.clearTimeout(resizeTimer);
		resizeTimer = null;
	}
	if (refreshTimer !== null) {
		window.clearTimeout(refreshTimer);
		refreshTimer = null;
	}
	resizeObserver?.disconnect();
	resizeObserver = null;
	htmlObserver?.disconnect();
	htmlObserver = null;
	transparencyQuery?.removeEventListener('change', scheduleRefresh);
	transparencyQuery = null;
	host?.remove();
	host = null;
	defs = null;
	started = false;
}
