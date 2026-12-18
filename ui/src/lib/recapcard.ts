// SivMusic Wrapped's share cards: six templates in three sizes (Story 9:16, Post 1:1, Banner 16:9),
// each a PNG drawn on a canvas, saved or copied. Drawn by hand, not captured from the slides: none
// of the three webviews can screenshot its own page, and a DOM-to-SVG copy taints the canvas on
// WebKit. Covers load with CORS (googleusercontent and ytimg allow it, see `artroom.svelte.ts`);
// anything else is never drawn, so the canvas can't taint and `toBlob` can't throw.
//
// Every word on a card is formatted by the caller (`buildCardData`); this file only draws. Each
// template has its own palette, set as bg + ink + pop so no pair drops below a readable contrast.
import { MARK_S, MARK_STROKE } from './components/LogoMark.svelte';
import { CARD_FORMATS, type CardFormat, type CardTemplate } from './wrapped';

export interface CardData {
	/** "Wrapped 2026" or "Wrapped 2026 — so far" */
	heading: string;
	/** Bottom right; the listener type. */
	badge?: string;
	footer: string;
	cover: {
		songLabel: string;
		song: { title: string; artist: string; cover?: string };
		minutes: string;
		minutesLabel: string;
		topArtistsLabel: string;
		topSongsLabel: string;
		artists: string[];
		songs: string[];
	};
	numbers: {
		minutes: string;
		minutesLabel: string;
		stats: { value: string; label: string }[];
	};
	top5: {
		kicker: string;
		song: { title: string; artist: string; cover?: string };
		songsLabel: string;
		artistsLabel: string;
		songs: { title: string; artist: string }[];
		artists: { name: string; detail: string }[];
	};
	heatmap: {
		big: string;
		bigLabel: string;
		streak: string;
		days: number[];
		legend: string;
	};
	decade: {
		kicker: string;
		label: string;
		secs: string;
		plays: string;
		note?: string;
	};
	comparison: {
		kicker: string;
		thisYear: { label: string; secs: number; text: string };
		lastYear: { label: string; secs: number; text: string };
		delta: string;
		deltaLabel: string;
	};
}

interface Palette {
	bg: string;
	ink: string;
	pop: string;
	popInk: string;
}

const PALETTES: Record<CardTemplate, Palette> = {
	cover: { bg: '#2DD4BF', ink: '#0B1020', pop: '#6D3BFF', popInk: '#F2F7FF' },
	numbers: { bg: '#0B1020', ink: '#F2F7FF', pop: '#2DD4BF', popInk: '#0B1020' },
	top5: { bg: '#6D3BFF', ink: '#F2F7FF', pop: '#FFE14D', popInk: '#0B1020' },
	heatmap: { bg: '#0B1030', ink: '#EAF0FF', pop: '#2DD4BF', popInk: '#0B1020' },
	decade: { bg: '#FFE14D', ink: '#0B1020', pop: '#6D3BFF', popInk: '#F2F7FF' },
	comparison: { bg: '#FF7A1A', ink: '#0B1020', pop: '#6D3BFF', popInk: '#F2F7FF' }
};

const BAND = '#0B1020';
const BAND_DIGITS = '#2DD4BF';
const BAND_LABEL = 'rgba(242,247,255,0.8)';
const DISPLAY = "'Montserrat Variable', ui-sans-serif, sans-serif";
const DIGITS = "'Oxanium Variable', 'Montserrat Variable', ui-sans-serif, sans-serif";
const font = (weight: number, px: number, family = DISPLAY) => `${weight} ${px}px ${family}`;

interface Frame {
	W: number;
	H: number;
	pad: number;
	headerY: number;
	logo: number;
	name: number;
	pillSize: number;
	pillY: number;
	footerY: number;
	footerSize: number;
	badgeY: number;
	/** `min(W, H)` — the unit most decorative sizes follow. */
	u: number;
}

function frame(format: CardFormat, rest: Omit<Frame, 'W' | 'H' | 'u'>): Frame {
	const { width, height } = CARD_FORMATS[format];
	return { ...rest, W: width, H: height, u: Math.min(width, height) };
}

const FRAMES: Record<CardFormat, Frame> = {
	story: frame('story', {
		pad: 88,
		headerY: 98,
		logo: 76,
		name: 54,
		pillSize: 30,
		pillY: 138,
		footerY: 1858,
		footerSize: 36,
		badgeY: 1846
	}),
	post: frame('post', {
		pad: 64,
		headerY: 60,
		logo: 54,
		name: 38,
		pillSize: 22,
		pillY: 92,
		footerY: 1026,
		footerSize: 26,
		badgeY: 1016
	}),
	banner: frame('banner', {
		pad: 48,
		headerY: 34,
		logo: 42,
		name: 30,
		pillSize: 19,
		pillY: 58,
		footerY: 640,
		footerSize: 24,
		badgeY: 630
	})
};

const load = (src: string) =>
	new Promise<HTMLImageElement | null>((done) => {
		const img = new Image();
		img.crossOrigin = 'anonymous';
		img.onload = () => done(img);
		img.onerror = () => done(null);
		img.src = src;
	});

function rounded(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number) {
	const rr = Math.max(0, Math.min(r, w / 2, h / 2));
	ctx.beginPath();
	ctx.moveTo(x + rr, y);
	ctx.arcTo(x + w, y, x + w, y + h, rr);
	ctx.arcTo(x + w, y + h, x, y + h, rr);
	ctx.arcTo(x, y + h, x, y, rr);
	ctx.arcTo(x, y, x + w, y, rr);
	ctx.closePath();
}

function alpha(hex: string, a: number): string {
	const n = parseInt(hex.slice(1), 16);
	return `rgba(${(n >> 16) & 255}, ${(n >> 8) & 255}, ${n & 255}, ${a})`;
}

function label(
	ctx: CanvasRenderingContext2D,
	text: string,
	x: number,
	y: number,
	fontStr: string,
	color: string,
	align: CanvasTextAlign = 'left',
	baseline: CanvasTextBaseline = 'alphabetic'
) {
	ctx.font = fontStr;
	ctx.fillStyle = color;
	ctx.textAlign = align;
	ctx.textBaseline = baseline;
	ctx.fillText(text, x, y);
}

/** `text` cut to `max` px with an ellipsis, by code point so an emoji is never split. */
function fit(ctx: CanvasRenderingContext2D, text: string, max: number): string {
	if (ctx.measureText(text).width <= max) return text;
	const chars = Array.from(text);
	let [lo, hi] = [0, chars.length];
	while (lo < hi) {
		const mid = (lo + hi + 1) >> 1;
		if (ctx.measureText(chars.slice(0, mid).join('') + '…').width <= max) lo = mid;
		else hi = mid - 1;
	}
	return chars.slice(0, lo).join('').trimEnd() + '…';
}

/** The largest px size, up to `px`, at which `text` fits `maxW` in the given face. */
function fitSize(
	ctx: CanvasRenderingContext2D,
	text: string,
	maxW: number,
	weight: number,
	px: number,
	family = DIGITS
): number {
	let size = px;
	ctx.font = font(weight, size, family);
	while (size > px * 0.4 && ctx.measureText(text).width > maxW) {
		size -= 2;
		ctx.font = font(weight, size, family);
	}
	return size;
}

/** `text` wrapped to `maxW`, at most `maxLines` lines; the last line gets an ellipsis if cut. */
function fitLines(
	ctx: CanvasRenderingContext2D,
	text: string,
	maxW: number,
	maxLines: number
): string[] {
	const lines: string[] = [];
	let cur = '';
	for (const word of text.split(/\s+/).filter(Boolean)) {
		const next = cur ? `${cur} ${word}` : word;
		ctx.font = ctx.font; // keep the caller's font
		if (ctx.measureText(next).width <= maxW) {
			cur = next;
			continue;
		}
		if (cur) lines.push(cur);
		cur = ctx.measureText(word).width <= maxW ? word : fit(ctx, word, maxW);
	}
	if (cur) lines.push(cur);
	if (lines.length <= maxLines) return lines;
	const kept = lines.slice(0, maxLines);
	const chars = Array.from(kept[maxLines - 1]);
	while (chars.length && ctx.measureText(chars.join('') + '…').width > maxW) chars.pop();
	kept[maxLines - 1] = chars.join('').trimEnd() + '…';
	return kept;
}

function logo(ctx: CanvasRenderingContext2D, x: number, y: number, size: number, color: string) {
	ctx.save();
	ctx.translate(x, y);
	ctx.scale(size / 200, size / 200);
	ctx.strokeStyle = color;
	ctx.lineWidth = MARK_STROKE;
	ctx.lineCap = 'round';
	ctx.lineJoin = 'round';
	ctx.stroke(new Path2D(MARK_S));
	ctx.restore();
}

/** A field of dots that shrink away from (`cx`, `cy`), the slides' halftone. */
function halftone(
	ctx: CanvasRenderingContext2D,
	W: number,
	H: number,
	cx: number,
	cy: number,
	reach: number,
	color: string,
	a = 0.12
) {
	ctx.fillStyle = alpha(color, a);
	for (let y = 14; y < H; y += 30) {
		for (let x = 14; x < W; x += 30) {
			const r = 5.5 * (1 - Math.hypot(x - cx, y - cy) / reach);
			if (r < 0.6) continue;
			ctx.beginPath();
			ctx.arc(x, y, r, 0, Math.PI * 2);
			ctx.fill();
		}
	}
}

/** A starburst sticker centred on (`x`, `y`). */
function sticker(
	ctx: CanvasRenderingContext2D,
	x: number,
	y: number,
	r: number,
	tiltDeg: number,
	text: string,
	fontStr: string,
	fill: string,
	ink: string
) {
	ctx.save();
	ctx.translate(x, y);
	ctx.rotate((tiltDeg * Math.PI) / 180);
	ctx.beginPath();
	const spikes = 14;
	for (let i = 0; i < spikes * 2; i++) {
		const a = (i / (spikes * 2)) * Math.PI * 2 - Math.PI / 2;
		const d = i % 2 ? r * 0.8 : r;
		ctx.lineTo(Math.cos(a) * d, Math.sin(a) * d);
	}
	ctx.closePath();
	ctx.fillStyle = fill;
	ctx.fill();
	ctx.fillStyle = ink;
	ctx.font = fontStr;
	ctx.textAlign = 'center';
	ctx.textBaseline = 'middle';
	ctx.fillText(text, 0, r * 0.05);
	ctx.restore();
}

/** A pill of `text`, right-aligned at `right`, centred on `cx`, or left at `left`. */
function pill(
	ctx: CanvasRenderingContext2D,
	text: string,
	at: { right?: number; cx?: number; left?: number },
	y: number,
	size: number,
	fill: string | null,
	ink: string,
	weight = 800
) {
	ctx.font = font(weight, size);
	const w = ctx.measureText(text).width + size * 1.9;
	const h = Math.round(size * 2.1);
	const x =
		at.right !== undefined
			? at.right - w
			: at.left !== undefined
				? at.left
				: (at.cx ?? 0) - w / 2;
	rounded(ctx, x, y - h / 2, w, h, h / 2);
	if (fill) {
		ctx.fillStyle = fill;
		ctx.fill();
	} else {
		ctx.lineWidth = Math.max(2, size * 0.12);
		ctx.strokeStyle = ink;
		ctx.stroke();
	}
	ctx.fillStyle = ink;
	ctx.textAlign = 'center';
	ctx.textBaseline = 'middle';
	ctx.fillText(text, x + w / 2, y + 2);
	return { x, y: y - h / 2, w, h };
}

function header(ctx: CanvasRenderingContext2D, f: Frame, pal: Palette, d: CardData) {
	logo(ctx, f.pad, f.headerY, f.logo, pal.ink);
	label(
		ctx,
		'SivMusic',
		f.pad + f.logo * 1.22,
		f.headerY + f.name * 1.08,
		font(900, f.name),
		pal.ink
	);
	pill(ctx, d.heading.toLocaleUpperCase(), { right: f.W - f.pad }, f.pillY, f.pillSize, null, pal.ink);
}

function footer(ctx: CanvasRenderingContext2D, f: Frame, pal: Palette, d: CardData) {
	label(ctx, d.footer, f.pad, f.footerY, font(900, f.footerSize), pal.ink);
	if (d.badge) {
		pill(ctx, d.badge, { right: f.W - f.pad }, f.badgeY, f.pillSize, pal.pop, pal.popInk);
	}
}

/** A square cover, cropped from the middle (a video thumbnail is 16:9); the mark when there is none. */
function drawCover(
	ctx: CanvasRenderingContext2D,
	img: HTMLImageElement | null,
	x: number,
	y: number,
	size: number,
	r: number,
	pal: Palette
) {
	ctx.save();
	rounded(ctx, x, y, size, size, r);
	ctx.clip();
	if (img) {
		const s = Math.min(img.naturalWidth, img.naturalHeight);
		ctx.drawImage(
			img,
			(img.naturalWidth - s) / 2,
			(img.naturalHeight - s) / 2,
			s,
			s,
			x,
			y,
			size,
			size
		);
	} else {
		ctx.fillStyle = pal.ink;
		ctx.fillRect(x, y, size, size);
		logo(ctx, x + size * 0.3, y + size * 0.3, size * 0.4, pal.bg);
	}
	ctx.restore();
}

/** A tilted polaroid with its tape; returns the unrotated box for sticker placement. */
function polaroid(
	ctx: CanvasRenderingContext2D,
	img: HTMLImageElement | null,
	cx: number,
	cy: number,
	w: number,
	tiltDeg: number,
	pal: Palette
) {
	const pad = w * 0.047;
	const foot = w * 0.155;
	const side = w - 2 * pad;
	const h = pad + side + foot;
	ctx.save();
	ctx.translate(cx, cy);
	ctx.rotate((tiltDeg * Math.PI) / 180);
	ctx.save();
	ctx.shadowColor = 'rgba(0,0,0,0.35)';
	ctx.shadowBlur = w * 0.1;
	ctx.shadowOffsetY = w * 0.04;
	ctx.fillStyle = '#ffffff';
	ctx.fillRect(-w / 2, -h / 2, w, h);
	ctx.restore();
	drawCover(ctx, img, -w / 2 + pad, -h / 2 + pad, side, side * 0.02, pal);
	ctx.fillStyle = 'rgba(255,255,255,0.6)';
	ctx.save();
	ctx.translate(0, -h / 2);
	ctx.rotate((-4 * Math.PI) / 180);
	ctx.fillRect(-w * 0.15, -w * 0.04, w * 0.3, w * 0.08);
	ctx.restore();
	ctx.restore();
	return { left: cx - w / 2, top: cy - h / 2, w, h };
}

/** The ink band of minutes (cover, numbers). */
function minutesBand(
	ctx: CanvasRenderingContext2D,
	x: number,
	y: number,
	w: number,
	h: number,
	digits: string,
	labelText: string,
	px: number
) {
	rounded(ctx, x, y, w, h, Math.min(44, h * 0.2));
	ctx.fillStyle = BAND;
	ctx.fill();
	const size = fitSize(ctx, digits, w - 80, 800, px);
	label(ctx, digits, x + w / 2, y + h * 0.62, font(800, size, DIGITS), BAND_DIGITS, 'center');
	label(
		ctx,
		fit(ctx, labelText, w - 80),
		x + w / 2,
		y + h * 0.62 + size * 0.36,
		font(700, Math.round(size * 0.24)),
		BAND_LABEL,
		'center'
	);
}

/** A title set over at most two lines, shrinking a little before wrapping gets tight. */
function titleBlock(
	ctx: CanvasRenderingContext2D,
	text: string,
	x: number,
	baseline: number,
	maxW: number,
	px: number,
	lineH: number,
	color: string,
	align: CanvasTextAlign = 'left',
	maxLines = 2
): number {
	ctx.font = font(900, px);
	const lines = fitLines(ctx, text, maxW, maxLines);
	lines.forEach((line, i) => label(ctx, line, x, baseline + i * lineH, font(900, px), color, align));
	return baseline + (lines.length - 1) * lineH;
}

// --- Templates ------------------------------------------------------------------------------

function coverTemplate(
	ctx: CanvasRenderingContext2D,
	f: Frame,
	pal: Palette,
	d: CardData,
	cover: HTMLImageElement | null
) {
	const C = d.cover;
	halftone(ctx, f.W, f.H, f.W, 0, 820, pal.ink, 0.13);
	halftone(ctx, f.W, f.H, 0, f.H, 720, pal.ink, 0.13);
	header(ctx, f, pal, d);
	if (f.H > f.W) {
		const box = polaroid(ctx, cover, f.W / 2, 568, 600, -3, pal);
		sticker(ctx, box.left + 24, box.top + 30, 96, -12, '#1', font(900, 78), pal.pop, pal.popInk);
		label(ctx, fit(ctx, C.songLabel.toLocaleUpperCase(), f.W - 2 * f.pad), f.W / 2, 978, font(800, 30), pal.ink, 'center');
		label(ctx, fit(ctx, C.song.title, f.W - 2 * f.pad), f.W / 2, 1058, font(900, 72), pal.ink, 'center');
		label(ctx, fit(ctx, C.song.artist, f.W - 2 * f.pad), f.W / 2, 1112, font(600, 40), alpha(pal.ink, 0.72), 'center');
		minutesBand(ctx, f.pad, 1160, f.W - 2 * f.pad, 236, C.minutes, C.minutesLabel, 150);
		const colW = f.W / 2 - f.pad - 30;
		const columns: [string, string[], number][] = [
			[C.topArtistsLabel, C.artists, f.pad],
			[C.topSongsLabel, C.songs, f.W / 2 + 30]
		];
		for (const [text, rows, x] of columns) {
			label(ctx, fit(ctx, text.toLocaleUpperCase(), colW), x, 1468, font(900, 30), pal.ink);
			rows.slice(0, 5).forEach((row, i) => {
				const y = 1530 + i * 60;
				label(ctx, String(i + 1), x, y, font(900, 36), pal.pop);
				label(ctx, fit(ctx, row, colW - 50), x + 50, y, font(700, 36), pal.ink);
			});
		}
	} else if (f.H === f.W) {
		const box = polaroid(ctx, cover, 288, 500, 380, -3, pal);
		sticker(ctx, box.left + 14, box.top + 20, 60, -12, '#1', font(900, 48), pal.pop, pal.popInk);
		const x0 = 540;
		const w = f.W - f.pad - x0;
		label(ctx, fit(ctx, C.songLabel.toLocaleUpperCase(), w), x0, 286, font(800, 22), pal.ink);
		titleBlock(ctx, C.song.title, x0, 348, w, 58, 60, pal.ink);
		label(ctx, fit(ctx, C.song.artist, w), x0, 452, font(600, 30), alpha(pal.ink, 0.72));
		minutesBand(ctx, x0, 520, w, 172, C.minutes, C.minutesLabel, 92);
		const cols: [string, string[], number][] = [
			[C.topArtistsLabel, C.artists, f.pad],
			[C.topSongsLabel, C.songs, x0]
		];
		for (const [text, rows, x] of cols) {
			label(ctx, fit(ctx, text.toLocaleUpperCase(), 440), x, 774, font(800, 22), pal.ink);
			rows.slice(0, 5).forEach((row, i) => {
				const y = 820 + i * 36;
				label(ctx, String(i + 1), x, y, font(900, 24), pal.pop);
				label(ctx, fit(ctx, row, 400), x + 34, y, font(700, 25), pal.ink);
			});
		}
	} else {
		const box = polaroid(ctx, cover, 190, 350, 260, -3, pal);
		sticker(ctx, box.left + 10, box.top + 14, 44, -12, '#1', font(900, 34), pal.pop, pal.popInk);
		const x0 = 360;
		const w = 400;
		label(ctx, fit(ctx, C.songLabel.toLocaleUpperCase(), w), x0, 184, font(800, 19), pal.ink);
		titleBlock(ctx, C.song.title, x0, 240, w, 46, 50, pal.ink);
		label(ctx, fit(ctx, C.song.artist, w), x0, 330, font(600, 26), alpha(pal.ink, 0.72));
		minutesBand(ctx, x0, 372, w, 152, C.minutes, C.minutesLabel, 82);
		const x1 = 800;
		const w1 = f.W - f.pad - x1;
		label(ctx, fit(ctx, C.topArtistsLabel.toLocaleUpperCase(), w1), x1, 184, font(800, 20), pal.ink);
		C.artists.slice(0, 5).forEach((name, i) => {
			const y = 226 + i * 46;
			label(ctx, String(i + 1), x1, y, font(900, 22), pal.pop);
			label(ctx, fit(ctx, name, w1 - 38), x1 + 38, y, font(700, 26), pal.ink);
		});
	}
	footer(ctx, f, pal, d);
}

function tile(
	ctx: CanvasRenderingContext2D,
	x: number,
	y: number,
	w: number,
	h: number,
	r: number,
	value: string,
	text: string,
	pal: Palette,
	valuePx: number,
	labelPx: number
) {
	rounded(ctx, x, y, w, h, r);
	ctx.fillStyle = alpha(pal.ink, 0.06);
	ctx.fill();
	ctx.lineWidth = 3;
	ctx.strokeStyle = alpha(pal.ink, 0.16);
	ctx.stroke();
	const size = fitSize(ctx, value, w - 40, 800, valuePx);
	label(ctx, value, x + w / 2, y + h * 0.56, font(800, size, DIGITS), pal.pop, 'center');
	label(ctx, fit(ctx, text, w - 36), x + w / 2, y + h * 0.56 + labelPx * 1.5, font(700, labelPx), pal.ink, 'center');
}

function numbersTemplate(
	ctx: CanvasRenderingContext2D,
	f: Frame,
	pal: Palette,
	d: CardData
) {
	const N = d.numbers;
	const tiles = N.stats.slice(0, 6);
	halftone(ctx, f.W, f.H, f.W, 0, 760, pal.ink, 0.08);
	halftone(ctx, f.W, f.H, 0, f.H, 700, pal.ink, 0.08);
	header(ctx, f, pal, d);
	if (f.H > f.W) {
		let size = fitSize(ctx, N.minutes, f.W - 2 * f.pad, 800, 210);
		label(ctx, N.minutes, f.W / 2, 470, font(800, size, DIGITS), pal.ink, 'center');
		label(ctx, fit(ctx, N.minutesLabel, f.W - 2 * f.pad), f.W / 2, 548, font(800, 46), pal.pop, 'center');
		const gap = 28;
		const w = (f.W - 2 * f.pad - gap) / 2;
		tiles.forEach((s, i) => {
			const x = f.pad + (i % 2) * (w + gap);
			const y = 660 + Math.floor(i / 2) * (330 + gap);
			tile(ctx, x, y, w, 330, 36, s.value, s.label, pal, 110, 30);
		});
	} else if (f.H === f.W) {
		const size = fitSize(ctx, N.minutes, f.W - 2 * f.pad, 800, 150);
		label(ctx, N.minutes, f.W / 2, 330, font(800, size, DIGITS), pal.ink, 'center');
		label(ctx, fit(ctx, N.minutesLabel, f.W - 2 * f.pad), f.W / 2, 385, font(800, 32), pal.pop, 'center');
		const gap = 20;
		const w = (f.W - 2 * f.pad - gap) / 2;
		tiles.forEach((s, i) => {
			const x = f.pad + (i % 2) * (w + gap);
			const y = 440 + Math.floor(i / 2) * (150 + 16);
			tile(ctx, x, y, w, 150, 26, s.value, s.label, pal, 62, 21);
		});
	} else {
		const lx = 259;
		const size = fitSize(ctx, N.minutes, 424, 800, 118);
		label(ctx, N.minutes, lx, 380, font(800, size, DIGITS), pal.ink, 'center');
		label(ctx, fit(ctx, N.minutesLabel, 424), lx, 432, font(800, 28), pal.pop, 'center');
		const x0 = 500;
		const gap = 14;
		const w = (f.W - f.pad - x0 - gap * 2) / 3;
		tiles.forEach((s, i) => {
			const x = x0 + (i % 3) * (w + gap);
			const y = 128 + Math.floor(i / 3) * (190 + 26);
			tile(ctx, x, y, w, 190, 24, s.value, s.label, pal, 54, 19);
		});
	}
	footer(ctx, f, pal, d);
}

interface ListRow {
	title: string;
	detail: string;
}

function listColumn(
	ctx: CanvasRenderingContext2D,
	x: number,
	y: number,
	w: number,
	heading: string,
	rows: ListRow[],
	step: number,
	titlePx: number,
	detailPx: number,
	rankPx: number,
	rankW: number,
	pal: Palette,
	headingPx: number
) {
	label(ctx, fit(ctx, heading.toLocaleUpperCase(), w), x, y, font(900, headingPx), pal.ink);
	rows.slice(0, 5).forEach((row, i) => {
		const ry = y + Math.round(step * 0.55) + i * step;
		label(ctx, String(i + 1), x, ry, font(900, rankPx), pal.pop);
		label(ctx, fit(ctx, row.title, w - rankW), x + rankW, ry, font(700, titlePx), pal.ink);
		label(
			ctx,
			fit(ctx, row.detail, w - rankW),
			x + rankW,
			ry + Math.round(detailPx * 1.2),
			font(500, detailPx),
			alpha(pal.ink, 0.78)
		);
	});
}

function top5Template(
	ctx: CanvasRenderingContext2D,
	f: Frame,
	pal: Palette,
	d: CardData,
	cover: HTMLImageElement | null
) {
	const T = d.top5;
	const songs: ListRow[] = T.songs.map((s) => ({ title: s.title, detail: s.artist }));
	const artists: ListRow[] = T.artists.map((a) => ({ title: a.name, detail: a.detail }));
	halftone(ctx, f.W, f.H, f.W, 0, 760, pal.ink, 0.09);
	halftone(ctx, f.W, f.H, 0, f.H, 700, pal.ink, 0.09);
	header(ctx, f, pal, d);
	if (f.H > f.W) {
		const box = polaroid(ctx, cover, 260, 520, 380, -4, pal);
		sticker(ctx, box.left + 6, box.top + 12, 62, 11, '#1', font(900, 48), pal.pop, pal.popInk);
		const x0 = 500;
		const w = f.W - f.pad - x0;
		label(ctx, fit(ctx, T.kicker.toLocaleUpperCase(), w), x0, 382, font(800, 26), pal.pop);
		titleBlock(ctx, T.song.title, x0, 462, w, 80, 82, pal.ink);
		label(ctx, fit(ctx, T.song.artist, w), x0, 606, font(600, 36), alpha(pal.ink, 0.8));
		listColumn(ctx, f.pad, 846, 440, T.songsLabel, songs, 150, 38, 24, 32, 50, pal, 30);
		listColumn(ctx, 556, 846, 436, T.artistsLabel, artists, 150, 38, 24, 32, 50, pal, 30);
	} else if (f.H === f.W) {
		const box = polaroid(ctx, cover, 152, 332, 220, -4, pal);
		sticker(ctx, box.left + 4, box.top + 8, 38, 11, '#1', font(900, 30), pal.pop, pal.popInk);
		const x0 = 310;
		const w = f.W - f.pad - x0;
		label(ctx, fit(ctx, T.kicker.toLocaleUpperCase(), w), x0, 268, font(800, 22), pal.pop);
		titleBlock(ctx, T.song.title, x0, 324, w, 52, 56, pal.ink);
		label(ctx, fit(ctx, T.song.artist, w), x0, 420, font(600, 28), alpha(pal.ink, 0.8));
		listColumn(ctx, f.pad, 520, 446, T.songsLabel, songs, 78, 28, 19, 24, 38, pal, 24);
		listColumn(ctx, 562, 520, 454, T.artistsLabel, artists, 78, 28, 19, 24, 38, pal, 24);
	} else {
		const box = polaroid(ctx, cover, 150, 352, 200, -4, pal);
		sticker(ctx, box.left + 2, box.top + 6, 34, 11, '#1', font(900, 27), pal.pop, pal.popInk);
		label(ctx, fit(ctx, T.kicker.toLocaleUpperCase(), 260), 150, 150, font(800, 17), pal.pop, 'center');
		listColumn(ctx, 300, 152, 410, T.songsLabel, songs, 74, 26, 18, 22, 36, pal, 22);
		listColumn(ctx, 756, 152, 396, T.artistsLabel, artists, 74, 26, 18, 22, 36, pal, 22);
	}
	footer(ctx, f, pal, d);
}

/** GitHub-style day strips, wrapped to `maxCols` weeks per strip; returns total height drawn. */
function drawDayStrips(
	ctx: CanvasRenderingContext2D,
	days: number[],
	x: number,
	y: number,
	maxCols: number,
	cell: number,
	gap: number,
	stripGap: number,
	pal: Palette
): number {
	if (!days.length) return 0;
	const chunk = maxCols * 7;
	let max = 1;
	for (const v of days) max = Math.max(max, v);
	const blockH = 7 * cell + 6 * gap;
	const strips = Math.ceil(days.length / chunk);
	for (let s = 0; s < strips; s++) {
		const slice = days.slice(s * chunk, (s + 1) * chunk);
		const top = y + s * (blockH + stripGap);
		slice.forEach((v, i) => {
			const col = Math.floor(i / 7);
			const row = i % 7;
			ctx.fillStyle =
				v > 0 ? alpha(pal.pop, 0.35 + 0.65 * Math.min(1, v / max)) : alpha(pal.ink, 0.09);
			rounded(ctx, x + col * (cell + gap), top + row * (cell + gap), cell, cell, cell * 0.22);
			ctx.fill();
		});
	}
	return strips * blockH + (strips - 1) * stripGap;
}

function heatmapTemplate(ctx: CanvasRenderingContext2D, f: Frame, pal: Palette, d: CardData) {
	const H = d.heatmap;
	halftone(ctx, f.W, f.H, f.W, 0, 780, pal.ink, 0.07);
	halftone(ctx, f.W, f.H, 0, f.H, 720, pal.ink, 0.07);
	header(ctx, f, pal, d);
	if (f.H > f.W) {
		const size = fitSize(ctx, H.big, f.W - 2 * f.pad, 800, 300);
		label(ctx, H.big, f.W / 2, 760, font(800, size, DIGITS), pal.pop, 'center');
		label(ctx, fit(ctx, H.bigLabel, f.W - 2 * f.pad), f.W / 2, 850, font(800, 48), pal.ink, 'center');
		label(ctx, fit(ctx, H.streak, f.W - 2 * f.pad), f.W / 2, 920, font(600, 34), alpha(pal.ink, 0.82), 'center');
		const cell = 28;
		const gap = 5;
		const maxW = f.W - 2 * f.pad;
		const cols = Math.min(27, Math.max(1, Math.ceil(H.days.length / 7)));
		const width = cols * cell + (cols - 1) * gap;
		drawDayStrips(ctx, H.days, (f.W - width) / 2, 1040, 27, cell, gap, 20, pal);
		label(ctx, fit(ctx, H.legend, maxW), f.W / 2, 1580, font(600, 28), alpha(pal.ink, 0.75), 'center');
	} else if (f.H === f.W) {
		const size = fitSize(ctx, H.big, f.W - 2 * f.pad, 800, 170);
		label(ctx, H.big, f.W / 2, 330, font(800, size, DIGITS), pal.pop, 'center');
		label(ctx, fit(ctx, H.bigLabel, f.W - 2 * f.pad), f.W / 2, 380, font(800, 32), pal.ink, 'center');
		label(ctx, fit(ctx, H.streak, f.W - 2 * f.pad), f.W / 2, 426, font(600, 26), alpha(pal.ink, 0.82), 'center');
		const cell = 24;
		const gap = 5;
		const cols = Math.min(27, Math.max(1, Math.ceil(H.days.length / 7)));
		const width = cols * cell + (cols - 1) * gap;
		drawDayStrips(ctx, H.days, (f.W - width) / 2, 480, 27, cell, gap, 20, pal);
		label(ctx, fit(ctx, H.legend, f.W - 2 * f.pad), f.W / 2, 942, font(600, 24), alpha(pal.ink, 0.75), 'center');
	} else {
		const lx = 239;
		const size = fitSize(ctx, H.big, 382, 800, 140);
		label(ctx, H.big, lx, 340, font(800, size, DIGITS), pal.pop, 'center');
		label(ctx, fit(ctx, H.bigLabel, 382), lx, 392, font(800, 26), pal.ink, 'center');
		label(ctx, fit(ctx, H.streak, 382), lx, 432, font(600, 22), alpha(pal.ink, 0.82), 'center');
		const cell = 21;
		const gap = 4;
		const cols = Math.min(27, Math.max(1, Math.ceil(H.days.length / 7)));
		const width = cols * cell + (cols - 1) * gap;
		const rx = 470;
		const rw = f.W - f.pad - rx;
		drawDayStrips(ctx, H.days, rx + (rw - width) / 2, 130, 27, cell, gap, 16, pal);
		label(ctx, fit(ctx, H.legend, rw), rx + rw / 2, 548, font(600, 24), alpha(pal.ink, 0.75), 'center');
	}
	footer(ctx, f, pal, d);
}

function decadeTemplate(ctx: CanvasRenderingContext2D, f: Frame, pal: Palette, d: CardData) {
	const D = d.decade;
	halftone(ctx, f.W, f.H, f.W, 0, 780, pal.ink, 0.12);
	halftone(ctx, f.W, f.H, 0, f.H, 700, pal.ink, 0.12);
	header(ctx, f, pal, d);
	const band = (
		x: number,
		y: number,
		w: number,
		h: number,
		px1: number,
		px2: number
	) => {
		rounded(ctx, x, y, w, h, Math.min(44, h * 0.2));
		ctx.fillStyle = pal.pop;
		ctx.fill();
		const s1 = fitSize(ctx, D.secs, w - 80, 800, px1, DISPLAY);
		label(ctx, D.secs, x + w / 2, y + h * 0.48, font(800, s1), pal.popInk, 'center');
		label(ctx, fit(ctx, D.plays, w - 80), x + w / 2, y + h * 0.48 + px2 * 1.25, font(600, px2), pal.popInk, 'center');
	};
	if (f.H > f.W) {
		label(ctx, fit(ctx, D.kicker.toLocaleUpperCase(), f.W - 2 * f.pad), f.W / 2, 620, font(800, 34), pal.ink, 'center');
		const size = fitSize(ctx, D.label, f.W - 2 * f.pad, 800, 300);
		label(ctx, D.label, f.W / 2, 980, font(800, size, DIGITS), pal.ink, 'center');
		band(f.pad, 1140, f.W - 2 * f.pad, 220, 64, 40);
		if (D.note) label(ctx, fit(ctx, D.note, f.W - 2 * f.pad), f.W / 2, 1470, font(600, 34), alpha(pal.ink, 0.82), 'center');
	} else if (f.H === f.W) {
		label(ctx, fit(ctx, D.kicker.toLocaleUpperCase(), f.W - 2 * f.pad), f.W / 2, 300, font(800, 26), pal.ink, 'center');
		const size = fitSize(ctx, D.label, f.W - 2 * f.pad, 800, 210);
		label(ctx, D.label, f.W / 2, 590, font(800, size, DIGITS), pal.ink, 'center');
		band(f.pad, 668, f.W - 2 * f.pad, 184, 50, 32);
		if (D.note) label(ctx, fit(ctx, D.note, f.W - 2 * f.pad), f.W / 2, 910, font(600, 28), alpha(pal.ink, 0.82), 'center');
	} else {
		const lx = 340;
		const size = fitSize(ctx, D.label, 600, 800, 150);
		label(ctx, D.label, lx, 400, font(800, size, DIGITS), pal.ink, 'center');
		const x0 = 700;
		const w = f.W - f.pad - x0;
		label(ctx, fit(ctx, D.kicker.toLocaleUpperCase(), w), x0, 240, font(800, 22), pal.ink);
		label(ctx, fit(ctx, D.secs, w), x0, 318, font(800, 46), pal.pop);
		label(ctx, fit(ctx, D.plays, w), x0, 374, font(600, 30), pal.ink);
		if (D.note) {
			ctx.font = font(600, 24);
			fitLines(ctx, D.note, w, 2).forEach((line, i) =>
				label(ctx, line, x0, 430 + i * 30, font(600, 24), alpha(pal.ink, 0.82))
			);
		}
	}
	footer(ctx, f, pal, d);
}

function bar(
	ctx: CanvasRenderingContext2D,
	centerX: number,
	baseline: number,
	barW: number,
	secs: number,
	max: number,
	maxH: number,
	fill: string,
	valueText: string,
	valuePx: number,
	labelText: string,
	labelPx: number,
	labelY: number,
	pal: Palette,
	valueMaxW: number
) {
	const h = Math.max(8, Math.round((maxH * secs) / max));
	const x = centerX - barW / 2;
	const y = baseline - h;
	rounded(ctx, x, y, barW, h, Math.min(36, barW * 0.16));
	ctx.fillStyle = fill;
	ctx.fill();
	const vs = fitSize(ctx, valueText, valueMaxW, 800, valuePx, DISPLAY);
	label(ctx, valueText, centerX, y - valuePx * 0.45, font(800, vs), pal.ink, 'center', 'alphabetic');
	label(ctx, fit(ctx, labelText, barW + 80), centerX, labelY, font(800, labelPx), pal.ink, 'center');
}

function comparisonTemplate(ctx: CanvasRenderingContext2D, f: Frame, pal: Palette, d: CardData) {
	const C = d.comparison;
	const max = Math.max(C.thisYear.secs, C.lastYear.secs, 1);
	halftone(ctx, f.W, f.H, f.W, 0, 760, pal.ink, 0.1);
	halftone(ctx, f.W, f.H, 0, f.H, 700, pal.ink, 0.1);
	header(ctx, f, pal, d);
	if (f.H > f.W) {
		label(ctx, fit(ctx, C.kicker.toLocaleUpperCase(), f.W - 2 * f.pad), f.W / 2, 320, font(800, 34), pal.ink, 'center');
		bar(ctx, 360, 1300, 260, C.thisYear.secs, max, 820, pal.pop, C.thisYear.text, 56, C.thisYear.label, 38, 1370, pal, 340);
		bar(ctx, 720, 1300, 260, C.lastYear.secs, max, 820, alpha(pal.ink, 0.24), C.lastYear.text, 56, C.lastYear.label, 38, 1370, pal, 340);
		pill(ctx, C.delta, { cx: f.W / 2 }, 1532, 60, pal.pop, pal.popInk, 900);
		label(ctx, fit(ctx, C.deltaLabel, f.W - 2 * f.pad), f.W / 2, 1672, font(600, 38), pal.ink, 'center');
	} else if (f.H === f.W) {
		label(ctx, fit(ctx, C.kicker.toLocaleUpperCase(), f.W - 2 * f.pad), f.W / 2, 198, font(800, 24), pal.ink, 'center');
		pill(ctx, C.delta, { cx: f.W / 2 }, 276, 36, pal.pop, pal.popInk, 900);
		bar(ctx, 380, 820, 180, C.thisYear.secs, max, 420, pal.pop, C.thisYear.text, 40, C.thisYear.label, 28, 872, pal, 290);
		bar(ctx, 700, 820, 180, C.lastYear.secs, max, 420, alpha(pal.ink, 0.24), C.lastYear.text, 40, C.lastYear.label, 28, 872, pal, 290);
		label(ctx, fit(ctx, C.deltaLabel, f.W - 2 * f.pad), f.W / 2, 932, font(600, 24), pal.ink, 'center');
	} else {
		bar(ctx, 220, 520, 140, C.thisYear.secs, max, 330, pal.pop, C.thisYear.text, 28, C.thisYear.label, 24, 562, pal, 190);
		bar(ctx, 500, 520, 140, C.lastYear.secs, max, 330, alpha(pal.ink, 0.24), C.lastYear.text, 28, C.lastYear.label, 24, 562, pal, 190);
		const x0 = 760;
		const w = f.W - f.pad - x0;
		label(ctx, fit(ctx, C.kicker.toLocaleUpperCase(), w), x0, 230, font(800, 22), pal.ink);
		pill(ctx, C.delta, { left: x0 }, 300, 40, pal.pop, pal.popInk, 900);
		ctx.font = font(600, 24);
		fitLines(ctx, C.deltaLabel, w, 2).forEach((line, i) =>
			label(ctx, line, x0, 372 + i * 30, font(600, 24), pal.ink)
		);
	}
	footer(ctx, f, pal, d);
}

const TEMPLATES: Record<
	CardTemplate,
	(ctx: CanvasRenderingContext2D, f: Frame, pal: Palette, d: CardData, cover: HTMLImageElement | null) => void
> = {
	cover: coverTemplate,
	numbers: numbersTemplate,
	top5: top5Template,
	heatmap: heatmapTemplate,
	decade: decadeTemplate,
	comparison: comparisonTemplate
};

/** The card as PNG bytes. All words come formatted in `d`; `opts` picks the template and size. */
export async function drawCard(
	d: CardData,
	opts: { template: CardTemplate; format: CardFormat }
): Promise<Uint8Array> {
	const f = FRAMES[opts.format];
	const pal = PALETTES[opts.template];
	const canvas = document.createElement('canvas');
	canvas.width = f.W;
	canvas.height = f.H;
	const ctx = canvas.getContext('2d');
	if (!ctx) throw new Error('no canvas');
	// A weight the page hasn't drawn yet is only fetched on demand, and the canvas won't wait.
	await Promise.all(
		[
			...[600, 700, 800, 900].map((w) => font(w, 40)),
			font(700, 40, DIGITS),
			font(800, 40, DIGITS)
		].map((face) => document.fonts.load(face).catch(() => null))
	);
	const src = d.cover.song.cover ?? d.top5.song.cover;
	const cover = src?.startsWith('https:') ? await load(src) : null;
	ctx.fillStyle = pal.bg;
	ctx.fillRect(0, 0, f.W, f.H);
	TEMPLATES[opts.template](ctx, f, pal, d, cover);
	const blob = await new Promise<Blob | null>((done) => canvas.toBlob(done, 'image/png'));
	if (!blob) throw new Error('no image');
	return new Uint8Array(await blob.arrayBuffer());
}
