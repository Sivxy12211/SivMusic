// Self-check for the English catalog: every literal `t('…')` / `tEn('…')` key in the UI sources
// must resolve to a non-empty string in en.json, including namespaces that store dotted keys flat
// (e.g. `smart["field.title"]`). Catches raw keys leaking into the UI that type-checking accepts
// but runtime lookup misses.
//
// @ts-nocheck: it reads the sources with node:fs, and ui/ has no Node types for svelte-check.
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { SMART_FIELDS, SMART_SORTS, SMART_SOURCES, starterTemplates } from './smartrules.ts';

const here = dirname(fileURLToPath(import.meta.url));
const src = join(here, '..');
const en = JSON.parse(readFileSync(join(here, 'locales/en.json'), 'utf8'));

const getPath = (obj, path) => path.split('.').reduce((acc, part) => acc?.[part], obj);

// Mirrors getNestedValue() in i18n.svelte.ts, including the flat dotted-key fallback.
function resolve(obj, path) {
	const direct = getPath(obj, path);
	if (direct !== undefined) return direct;
	const parts = path.split('.');
	for (let i = parts.length - 1; i > 0; i--) {
		const parent = getPath(obj, parts.slice(0, i).join('.'));
		if (parent && typeof parent === 'object') {
			const rest = parts.slice(i).join('.');
			if (Object.hasOwn(parent, rest)) return parent[rest];
		}
	}
	return undefined;
}

const fail = (msg) => {
	throw new Error(`FAIL: ${msg}`);
};
const ok = (cond, msg) => {
	if (!cond) fail(msg);
};

const walk = (dir, out = []) => {
	for (const name of readdirSync(dir)) {
		const full = join(dir, name);
		if (statSync(full).isDirectory()) walk(full, out);
		else if (/\.(svelte|ts|mjs)$/.test(name) && !/\.check\.(ts|mjs)$/.test(name)) out.push(full);
	}
	return out;
};

const missing = [];
const seen = new Set();
for (const file of walk(src)) {
	const text = readFileSync(file, 'utf8');
	for (const m of text.matchAll(/\b(?:t|tEn)\(\s*(?:'([^'\\]+)'|`([^`$\\]+)`)/g)) {
		const key = m[1] ?? m[2];
		if (!key || !key.includes('.')) continue;
		seen.add(key);
		const val = resolve(en, key);
		if (typeof val !== 'string' || val === '') {
			missing.push(`${file.slice(src.length + 1)}: ${key}`);
		}
	}
}
ok(seen.size > 100, `expected to scan many keys, saw ${seen.size}`);
ok(missing.length === 0, `unresolved translation keys:\n  ${missing.join('\n  ')}`);

// Dynamic smart-playlist keys: every option the rule editor can render must resolve too.
const dyn = [];
for (const f of SMART_FIELDS) {
	dyn.push(`smart.field.${f.field}`);
	for (const op of f.ops) {
		dyn.push(`smart.op.${op.op}`);
		for (const c of op.choices ?? []) dyn.push(`smart.${c === 'streamed' || c === 'local' || c === 'downloaded' ? 'source' : 'x'}.${c}`);
	}
}
for (const s of SMART_SORTS) dyn.push(`smart.sort.${s}`);
for (const s of SMART_SOURCES) dyn.push(`smart.source.${s}`);
for (const tpl of starterTemplates(() => '')) {
	if (tpl.nameKey) dyn.push(tpl.nameKey);
	if (tpl.descKey) dyn.push(tpl.descKey);
}
const dynMissing = dyn.filter((k) => typeof resolve(en, k) !== 'string' || resolve(en, k) === '');
ok(dynMissing.length === 0, `unresolved dynamic smart keys:\n  ${dynMissing.join('\n  ')}`);

console.log('ok');
