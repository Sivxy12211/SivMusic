// Self-check for the smart playlist rule helpers (S6), run by run-checks.mjs with Node's
// type stripping. It mirrors the Rust validator's operator and value rules so a rule the editor
// lets you save is one `smart.rs` accepts, and a description never comes out blank.
import {
	SMART_FIELDS,
	SMART_SORTS,
	SMART_RULES_VERSION,
	defaultValue,
	describeCondition,
	describeRules,
	fieldSpec,
	fromEditorValue,
	normalizeRules,
	parseRules,
	serializeRules,
	starterTemplates,
	toEditorValue,
	validateRules,
	type SmartCondition,
	type SmartRules,
	type Translate
} from './smartrules.ts';

// Tiny assert shim: the UI tsconfig has no Node types, and the check only needs equality, truth
// and pattern matching. Every failure throws, which is what run-checks.mjs looks for.
const show = (x: unknown): string => {
	try {
		return JSON.stringify(x);
	} catch {
		return String(x);
	}
};
const assert = {
	ok(v: unknown, msg = 'expected truthy'): void {
		if (!v) throw new Error(`assert.ok: ${msg} (got ${show(v)})`);
	},
	equal(a: unknown, b: unknown, msg = ''): void {
		if (!Object.is(a, b)) throw new Error(`assert.equal ${msg}: ${show(a)} !== ${show(b)}`);
	},
	deepEqual(a: unknown, b: unknown, msg = ''): void {
		if (show(a) !== show(b)) throw new Error(`assert.deepEqual ${msg}: ${show(a)} !== ${show(b)}`);
	},
	match(s: string, re: RegExp): void {
		if (!re.test(s)) throw new Error(`assert.match: ${show(s)} !~ ${re}`);
	}
};

const all = (conditions: SmartCondition[]): SmartRules => ({
	version: SMART_RULES_VERSION,
	match: 'all',
	conditions
});

// --- every field/operator pair has a valid default value -----------------------------------------
for (const f of SMART_FIELDS) {
	assert.ok(f.ops.length > 0, `${f.field} has operators`);
	for (const op of f.ops) {
		// Text defaults start blank in the editor (so the placeholder shows); supply text to prove
		// the rest of the shape validates.
		const value = op.value === 'text' ? 'sample' : defaultValue(op);
		const c = { field: f.field, op: op.op, value };
		assert.equal(
			validateRules(all([c])),
			null,
			`default for ${f.field}/${op.op} should validate`
		);
	}
}

// --- unknown field / operator / bad values are rejected ------------------------------------------
assert.match(validateRules(all([{ field: 'bpm', op: 'is', value: 120 }])) ?? '', /isn't supported/);
assert.match(validateRules(all([{ field: 'title', op: 'atLeast', value: 'x' }])) ?? '', /isn't supported/);
assert.match(validateRules(all([{ field: 'title', op: 'contains', value: '   ' }])) ?? '', /some text/);
assert.match(validateRules(all([{ field: 'plays', op: 'atLeast', value: -1 }])) ?? '', /zero or more/);
assert.match(
	validateRules(all([{ field: 'duration', op: 'between', value: { min: 300, max: 100 } }])) ?? '',
	/can't be greater/
);
assert.match(
	validateRules(all([{ field: 'duration', op: 'between', value: { min: 100 } }])) ?? '',
	/both a minimum and a maximum/
);
assert.match(validateRules(all([{ field: 'source', op: 'is', value: 'vinyl' }])) ?? '', /Pick one of/);
// Field-specific operators the Rust evaluator doesn't handle must not validate.
assert.match(validateRules(all([{ field: 'year', op: 'atLeast', value: 2020 }])) ?? '', /isn't supported/);
assert.match(validateRules(all([{ field: 'plays', op: 'is', value: 3 }])) ?? '', /isn't supported/);
assert.match(
	validateRules(all([{ field: 'lastPlayed', op: 'inLastDays', value: 'soon' }])) ?? '',
	/zero or more/
);
assert.equal(validateRules(all([{ field: 'lastPlayed', op: 'never', value: null }])), null);
assert.equal(validateRules(all([{ field: 'duration', op: 'between', value: [180, 300] }])), null);

// --- condition count ceiling ---------------------------------------------------------------------
const many: SmartCondition[] = Array.from({ length: 51 }, () => ({
	field: 'title',
	op: 'contains',
	value: 'a'
}));
assert.match(validateRules(all(many)) ?? '', /at most 50/);
assert.equal(validateRules(all(many.slice(0, 50))), null);

// --- duration editor units: seconds stored, minutes shown ----------------------------------------
const dur = fieldSpec('duration')!.ops[0];
assert.deepEqual(fromEditorValue(dur, { min: 3, max: 5 }), { min: 180, max: 300 });
assert.deepEqual(toEditorValue(dur, { min: 180, max: 300 }), { min: 3, max: 5 });
// A scalar minutes unit (no shipped operator uses one yet, but the helpers stay general).
const scalarMin = { op: 'x', value: 'number', unit: 'minutes' } as const;
assert.equal(fromEditorValue(scalarMin, 4.5), 270);
assert.equal(toEditorValue(scalarMin, 270), 4.5);
assert.deepEqual(toEditorValue(dur, [180, 300]), { min: 3, max: 5 });
assert.deepEqual(fromEditorValue(dur, { min: 3, max: 5 }), { min: 180, max: 300 });
const playOp = fieldSpec('plays')!.ops[0];
assert.equal(fromEditorValue(playOp, 5), 5);
assert.equal(toEditorValue(playOp, 5), 5);

// --- serialization round-trips; parse is tolerant ------------------------------------------------
const rules = all([
	{ field: 'plays', op: 'atLeast', value: 3 },
	{ field: 'title', op: 'contains', value: '  ' }, // dropped by normalize
	{ field: 'album', op: 'is', value: 'Discovery' }
]);
const raw = serializeRules(rules);
assert.deepEqual(parseRules(raw), {
	version: 1,
	match: 'all',
	conditions: [
		{ field: 'plays', op: 'atLeast', value: 3 },
		{ field: 'album', op: 'is', value: 'Discovery' }
	]
});
assert.deepEqual(parseRules('not json'), { version: 1, match: 'all', conditions: [] });
assert.deepEqual(parseRules('{"conditions":[{"field":"year","op":"is","value":1999}],"match":"weird"}'), {
	version: 1,
	match: 'all',
	conditions: [{ field: 'year', op: 'is', value: 1999 }]
});
assert.equal(parseRules('{"version":99,"conditions":[]}').version, 1);
// normalize keeps only the three canonical keys per condition
const dirty = { version: 7, match: 'any', conditions: [{ field: 'plays', op: 'atLeast', value: 2, extra: true }] } as unknown as SmartRules;
assert.deepEqual(normalizeRules(dirty), {
	version: 1,
	match: 'any',
	conditions: [{ field: 'plays', op: 'atLeast', value: 2 }]
});

// --- starter templates: four, named, valid, and matching what they claim -------------------------
const templates = starterTemplates(2026);
assert.deepEqual(
	templates.map((t) => t.key),
	['on_repeat', 'forgotten_favourites', 'discoveries_this_year', 'local_only']
);
for (const tpl of templates) {
	assert.equal(validateRules(tpl.rules), null, `${tpl.key} validates`);
	assert.ok(SMART_SORTS.includes(tpl.sort), `${tpl.key} has a known sort`);
	assert.ok(tpl.rules.conditions.length > 0);
}
const disc = templates.find((t) => t.key === 'discoveries_this_year')!;
assert.deepEqual(disc.rules.conditions, [{ field: 'firstPlayedYear', op: 'is', value: 2026 }]);
const local = templates.find((t) => t.key === 'local_only')!;
assert.deepEqual(local.rules.conditions, [{ field: 'source', op: 'is', value: 'local' }]);
const forgot = templates.find((t) => t.key === 'forgotten_favourites')!;
assert.equal(forgot.rules.conditions.some((c) => c.field === 'lastPlayed' && c.op === 'notInLastDays'), true);
assert.equal(templates[0].limit, 50);
assert.equal(local.limit, null);

// --- descriptions use the translator for every piece ---------------------------------------------
const dict: Record<string, string> = {
	'smart.field.duration': 'Duration',
	'smart.field.lastPlayed': 'Last played',
	'smart.field.plays': 'Plays',
	'smart.field.source': 'Source',
	'smart.field.title': 'Title',
	'smart.op.between': 'between',
	'smart.op.notInLastDays': 'not in the last',
	'smart.op.atLeast': 'at least',
	'smart.op.is': 'is',
	'smart.op.contains': 'contains',
	'smart.op.never': 'never',
	'smart.unit.minutes': 'minutes',
	'smart.unit.days': 'days',
	'smart.source.local': 'local',
	'smart.desc.text': '{field} {op} "{value}"',
	'smart.desc.number': '{field} {op} {value}{unit}',
	'smart.desc.range': '{field} {op} {min} and {max}{unit}',
	'smart.desc.never': '{field} never played',
	'smart.desc.choice': '{field} {op} {value}',
	'smart.match_everything': 'Every song in your library',
	'smart.joiner.all': 'and',
	'smart.joiner.any': 'or'
};
const tr: Translate = (key, params) =>
	(dict[key] ?? key).replace(/\{(\w+)\}/g, (_, k) => String(params?.[k] ?? ''));
assert.equal(tr('smart.desc.range', { field: 'Duration', op: 'between', min: 3, max: 5, unit: ' minutes' }), 'Duration between 3 and 5 minutes');
assert.equal(
	describeCondition({ field: 'duration', op: 'between', value: { min: 180, max: 300 } }, tr),
	'Duration between 3 and 5 minutes'
);
assert.equal(
	describeCondition({ field: 'lastPlayed', op: 'notInLastDays', value: 90 }, tr),
	'Last played not in the last 90 days'
);
assert.equal(describeCondition({ field: 'plays', op: 'atLeast', value: 5 }, tr), 'Plays at least 5');
assert.equal(describeCondition({ field: 'title', op: 'contains', value: 'love' }, tr), 'Title contains "love"');
assert.equal(describeCondition({ field: 'source', op: 'is', value: 'local' }, tr), 'Source is local');
assert.equal(describeCondition({ field: 'lastPlayed', op: 'never', value: null }, tr), 'Last played never played');
assert.equal(
	describeRules(all([{ field: 'plays', op: 'atLeast', value: 5 }, { field: 'source', op: 'is', value: 'local' }]), tr),
	'Plays at least 5 and Source is local'
);
assert.equal(
	describeRules({ version: 1, match: 'any', conditions: [{ field: 'plays', op: 'atLeast', value: 5 }, { field: 'source', op: 'is', value: 'local' }] }, tr),
	'Plays at least 5 or Source is local'
);
assert.equal(describeRules(all([]), tr), 'Every song in your library');
// An unknown operator drops to the field label instead of throwing.
assert.equal(describeCondition({ field: 'plays', op: 'bogus', value: 1 }, tr), 'Plays');

console.log('ok');
