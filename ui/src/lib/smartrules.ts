// Pure rule helpers for smart playlists (S6). No Svelte, no Tauri: the editor, the checks and the
// playlist page all share one definition of what a field accepts, how a rule reads in a sentence,
// and what the starter templates contain.
//
// The canonical shapes mirror `src-tauri/src/smart.rs`: field keys are camelCase, operators keep
// Rust's spelling, and a condition's value is whatever that operator takes (string, number, {min,max}).

export type SmartSort = 'plays' | 'lastPlayed' | 'firstPlayed' | 'title' | 'artist' | 'random';
export type SmartMatch = 'all' | 'any';
export type SmartCondition = { field: string; op: string; value: unknown };
export type SmartRules = { version: number; match: SmartMatch; conditions: SmartCondition[] };

export const SMART_RULES_VERSION = 1;
export const SMART_MAX_CONDITIONS = 50;
export const SMART_MAX_LIMIT = 1000;

export const SMART_SORTS: SmartSort[] = [
	'plays',
	'lastPlayed',
	'firstPlayed',
	'title',
	'artist',
	'random'
];

export type ValueKind = 'text' | 'number' | 'range' | 'none' | 'choice';
export type OpSpec = { op: string; value: ValueKind; choices?: string[]; unit?: 'minutes' };
export type FieldSpec = { field: string; ops: OpSpec[] };

export const SMART_SOURCES = ['streamed', 'local', 'downloaded'] as const;

export const SMART_FIELDS: FieldSpec[] = [
	{ field: 'title', ops: [{ op: 'contains', value: 'text' }, { op: 'is', value: 'text' }, { op: 'isNot', value: 'text' }] },
	{ field: 'artist', ops: [{ op: 'contains', value: 'text' }, { op: 'is', value: 'text' }, { op: 'isNot', value: 'text' }] },
	{ field: 'album', ops: [{ op: 'contains', value: 'text' }, { op: 'is', value: 'text' }, { op: 'isNot', value: 'text' }] },
	{ field: 'year', ops: [{ op: 'is', value: 'number' }, { op: 'between', value: 'range' }] },
	{ field: 'duration', ops: [{ op: 'between', value: 'range', unit: 'minutes' }] },
	{ field: 'plays', ops: [{ op: 'atLeast', value: 'number' }, { op: 'atMost', value: 'number' }] },
	{ field: 'minutesListened', ops: [{ op: 'atLeast', value: 'number' }, { op: 'atMost', value: 'number' }] },
	{ field: 'lastPlayed', ops: [{ op: 'inLastDays', value: 'number' }, { op: 'notInLastDays', value: 'number' }, { op: 'never', value: 'none' }] },
	{ field: 'firstPlayedYear', ops: [{ op: 'is', value: 'number' }, { op: 'atLeast', value: 'number' }, { op: 'atMost', value: 'number' }, { op: 'between', value: 'range' }] },
	{ field: 'source', ops: [{ op: 'is', value: 'choice', choices: [...SMART_SOURCES] }, { op: 'isNot', value: 'choice', choices: [...SMART_SOURCES] }] }
];

export function fieldSpec(field: string): FieldSpec | undefined {
	return SMART_FIELDS.find((f) => f.field === field);
}

export function opSpec(field: string, op: string): OpSpec | undefined {
	return fieldSpec(field)?.ops.find((o) => o.op === op);
}

/** The value a freshly picked field/operator starts with. `scale` turns the stored unit (seconds
 *  for duration) into the editor unit (minutes). */
export function defaultValue(spec: OpSpec): unknown {
	switch (spec.value) {
		case 'text':
			return '';
		case 'number':
			return 1;
		case 'range':
			return spec.unit === 'minutes' ? { min: 1, max: 5 } : { min: 2000, max: 2026 };
		case 'choice':
			return spec.choices?.[0] ?? '';
		case 'none':
			return null;
	}
}

/** Stored value → editor value (duration seconds become decimal minutes). */
export function toEditorValue(spec: OpSpec, value: unknown): unknown {
	if (spec.unit !== 'minutes') return value;
	const m = (x: number) => Math.round((x / 60) * 10) / 10;
	if (spec.value === 'range') {
		const r = range(value);
		return r ? { min: m(r.min), max: m(r.max) } : { min: 0, max: 0 };
	}
	const n = typeof value === 'number' ? value : Number(value);
	return Number.isFinite(n) ? m(n) : 0;
}

/** Editor value → stored value (duration minutes become whole seconds). */
export function fromEditorValue(spec: OpSpec, value: unknown): unknown {
	if (spec.unit !== 'minutes') return value;
	const s = (x: number) => Math.max(0, Math.round(x * 60));
	if (spec.value === 'range') {
		const r = range(value);
		return r ? { min: s(r.min), max: s(r.max) } : { min: 0, max: 0 };
	}
	const n = typeof value === 'number' ? value : Number(value);
	return Number.isFinite(n) ? s(n) : 0;
}

function isNum(x: unknown): x is number {
	return typeof x === 'number' && Number.isFinite(x);
}

function range(v: unknown): { min: number; max: number } | null {
	const r = Array.isArray(v)
		? { min: v[0], max: v[1] }
		: v && typeof v === 'object'
			? (v as { min?: unknown; max?: unknown })
			: null;
	if (!r || !isNum(r.min) || !isNum(r.max)) return null;
	return { min: r.min, max: r.max };
}

/** Mirrors `validate` in smart.rs: same operators, same value shapes, same bounds. Returns a
 *  plain-English reason, or null when the rules can be saved. */
export function validateRules(rules: SmartRules): string | null {
	if (!Array.isArray(rules.conditions)) return 'The rules are malformed.';
	if (rules.conditions.length > SMART_MAX_CONDITIONS)
		return `A smart playlist can have at most ${SMART_MAX_CONDITIONS} rules.`;
	for (const c of rules.conditions) {
		const spec = fieldSpec(c.field);
		if (!spec) return `Rule field "${String(c.field ?? '').trim()}" isn't supported.`;
		const op = opSpec(c.field, c.op);
		if (!op)
			return String(c.op ?? '').trim()
				? `Operator "${c.op}" isn't supported for ${c.field}.`
				: 'Pick an operator for this rule.';
		switch (op.value) {
			case 'text':
				if (typeof c.value !== 'string' || !c.value.trim()) return 'Enter some text for this rule.';
				break;
			case 'number': {
				const n = typeof c.value === 'string' ? Number(c.value) : c.value;
				if (!isNum(n) || n < 0) return 'Enter a number of zero or more for this rule.';
				break;
			}
			case 'range': {
				const r = range(c.value);
				if (!r) return 'Enter both a minimum and a maximum for this rule.';
				if (r.min < 0 || r.max < 0) return 'Enter numbers of zero or more for this rule.';
				if (r.min > r.max) return "The minimum can't be greater than the maximum.";
				break;
			}
			case 'choice':
				if (typeof c.value !== 'string' || !op.choices?.includes(c.value))
					return `Pick one of: ${(op.choices ?? []).join(', ')}.`;
				break;
			case 'none':
				break;
		}
	}
	return null;
}

/** Whether a condition's value is complete enough to be evaluated and shown. */
export function conditionReady(c: SmartCondition): boolean {
	const spec = opSpec(c.field, c.op);
	if (!spec) return false;
	switch (spec.value) {
		case 'text':
			return typeof c.value === 'string' && c.value.trim().length > 0;
		case 'number':
			return isNum(c.value) && c.value >= 0;
		case 'range': {
			const r = range(c.value);
			return !!r && r.min >= 0 && r.max >= 0 && r.min <= r.max;
		}
		case 'choice':
			return typeof c.value === 'string' && !!spec.choices?.includes(c.value);
		case 'none':
			return true;
	}
}

/** Strip empty conditions, normalise the version, and keep only the three rule keys. */
export function normalizeRules(rules: SmartRules): SmartRules {
	return {
		version: SMART_RULES_VERSION,
		match: rules.match === 'any' ? 'any' : 'all',
		conditions: (rules.conditions ?? [])
			.filter(conditionReady)
			.map((c) => ({ field: c.field, op: c.op, value: c.value }))
	};
}

export function serializeRules(rules: SmartRules): string {
	return JSON.stringify(normalizeRules(rules));
}

/** Tolerant parse: malformed JSON or unknown shapes fall back to an empty match-all document. */
export function parseRules(raw: string): SmartRules {
	try {
		const v = JSON.parse(raw) as Partial<SmartRules> | null;
		if (!v || typeof v !== 'object') return { version: SMART_RULES_VERSION, match: 'all', conditions: [] };
		const conditions = Array.isArray(v.conditions)
			? v.conditions
					.filter((c): c is SmartCondition => !!c && typeof c === 'object')
					.map((c) => ({ field: String(c.field ?? ''), op: String(c.op ?? ''), value: c.value }))
			: [];
		return { version: SMART_RULES_VERSION, match: v.match === 'any' ? 'any' : 'all', conditions };
	} catch {
		return { version: SMART_RULES_VERSION, match: 'all', conditions: [] };
	}
}

export type Translate = (key: string, params?: Record<string, string | number>) => string;

/** e.g. "Duration between 3 and 5 minutes", "Last played not in the last 30 days". */
export function describeCondition(c: SmartCondition, t: Translate): string {
	const field = t(`smart.field.${c.field}`);
	const op = opSpec(c.field, c.op);
	if (!op) return field;
	if (op.value === 'none') return t(`smart.desc.${c.op}`, { field });
	if (op.value === 'choice') return t('smart.desc.choice', { field, op: t(`smart.op.${c.op}`), value: t(`smart.source.${String(c.value)}`) });
	if (op.value === 'text') return t('smart.desc.text', { field, op: t(`smart.op.${c.op}`), value: String(c.value ?? '') });
	if (op.value === 'range') {
		const r = range(c.value);
		const scale = op.unit === 'minutes' ? 60 : 1;
		const a = r ? Math.round((r.min / scale) * 10) / 10 : 0;
		const b = r ? Math.round((r.max / scale) * 10) / 10 : 0;
		const unit = op.unit === 'minutes' ? ` ${t('smart.unit.minutes')}` : '';
		return t('smart.desc.range', { field, op: t(`smart.op.${c.op}`), min: a, max: b, unit });
	}
	const unit =
		c.field === 'lastPlayed'
			? ` ${t('smart.unit.days')}`
			: c.field === 'minutesListened'
				? ` ${t('smart.unit.minutes')}`
				: '';
	return t('smart.desc.number', { field, op: t(`smart.op.${c.op}`), value: String(c.value ?? ''), unit });
}

export function describeRules(rules: SmartRules, t: Translate): string {
	const list = rules.conditions.filter(conditionReady);
	if (!list.length) return t('smart.match_everything');
	const joiner = t(rules.match === 'any' ? 'smart.joiner.any' : 'smart.joiner.all');
	return list.map((c) => describeCondition(c, t)).join(` ${joiner} `);
}

export type StarterTemplate = {
	key: string;
	nameKey: string;
	icon: string;
	sort: SmartSort;
	limit: number | null;
	rules: SmartRules;
};

/** The four starter templates the editor offers, in display order. `year` pins "Discoveries this
 *  year" to the local calendar year the caller passes in. */
export function starterTemplates(year: number): StarterTemplate[] {
	const all = (conditions: SmartCondition[]): SmartRules => ({ version: SMART_RULES_VERSION, match: 'all', conditions });
	return [
		{
			key: 'on_repeat',
			nameKey: 'smart.template.on_repeat',
			icon: 'repeat',
			sort: 'plays',
			limit: 50,
			rules: all([{ field: 'plays', op: 'atLeast', value: 5 }])
		},
		{
			key: 'forgotten_favourites',
			nameKey: 'smart.template.forgotten_favourites',
			icon: 'clock',
			sort: 'plays',
			limit: 100,
			rules: all([
				{ field: 'plays', op: 'atLeast', value: 3 },
				{ field: 'lastPlayed', op: 'notInLastDays', value: 90 }
			])
		},
		{
			key: 'discoveries_this_year',
			nameKey: 'smart.template.discoveries_this_year',
			icon: 'compass',
			sort: 'firstPlayed',
			limit: 100,
			rules: all([{ field: 'firstPlayedYear', op: 'is', value: year }])
		},
		{
			key: 'local_only',
			nameKey: 'smart.template.local_only',
			icon: 'disc',
			sort: 'title',
			limit: null,
			rules: all([{ field: 'source', op: 'is', value: 'local' }])
		}
	];
}

/** Icons the editor can pick from (`icon` is stored as this short key). */
export const SMART_ICONS = ['sparkles', 'repeat', 'clock', 'compass', 'disc', 'star'] as const;
