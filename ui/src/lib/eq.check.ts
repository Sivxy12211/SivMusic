// Self-check for the equalizer's shared vocabulary (`eq.ts`), run by `pnpm test`:
//
//     node --experimental-strip-types ui/src/lib/eq.check.ts
import {
	EQ_BANDS,
	EQ_BAND_LIMIT,
	EQ_PRESETS,
	bandLabel,
	flatBands,
	formatEqDb,
	formatPan,
	presetOf,
	roundEq
} from './eq.ts';

function eq<T>(got: T, want: T, what: string): void {
	const [g, w] = [JSON.stringify(got), JSON.stringify(want)];
	if (g !== w) throw new Error(`FAIL: ${what}: got ${g}, want ${w}`);
}

eq(EQ_BANDS.length, 10, 'ten ISO bands');
eq(EQ_BANDS[0], 31, 'lowest band 31 Hz');
eq(EQ_BANDS[9], 16000, 'highest band 16 kHz');
eq(bandLabel(31), '31', 'Hz label below 1k');
eq(bandLabel(1000), '1k', 'kHz label at 1k');
eq(bandLabel(16000), '16k', 'kHz label at 16k');

for (const preset of EQ_PRESETS) {
	eq(preset.bands.length, 10, `${preset.id} has ten bands`);
	if (preset.bands.some((b) => Math.abs(b) > EQ_BAND_LIMIT)) {
		throw new Error(`FAIL: ${preset.id} exceeds ±${EQ_BAND_LIMIT} dB`);
	}
	eq(presetOf({ bandsDb: [...preset.bands] }), preset.id, `${preset.id} round-trips`);
}
eq(presetOf({ bandsDb: [0.5, 1, 2, 3, 4, 5, 6, 7, 8, 9] }), null, 'custom curve has no preset');
eq(presetOf({ bandsDb: flatBands() }), 'flat', 'flat bands match Flat');

eq(roundEq(1.26), 1.3, 'round one decimal');
eq(roundEq(-2.44), -2.4, 'round negative one decimal');
eq(formatEqDb(0), '0', 'zero prints bare');
eq(formatEqDb(3), '+3.0', 'positive gets a plus');
eq(formatEqDb(-2.5), '-2.5', 'negative keeps its sign');
eq(formatPan(0), 'C', 'centre');
eq(formatPan(-0.4), 'L 40', 'left percentage');
eq(formatPan(0.25), 'R 25', 'right percentage');

console.log('ok');
