// Rebrand pass: Limusic -> SivMusic. Deterministic, ordered replacements.
// ONE-SHOT MIGRATION RECORD: this was run once on the pristine Limusic v1.6.0-rc.4 copy
// on 2026-12-17 (189 files rewritten, 10 paths renamed). DO NOT RE-RUN IT: README.md,
// NOTICE and FORK-NOTES.md now cite upstream Limusic by name on purpose, and running
// this again would rewrite those credits into SivMusic links.
import { readdirSync, readFileSync, writeFileSync, renameSync, statSync } from 'node:fs';
import { join, extname, basename, dirname } from 'node:path';

const ROOT = process.cwd();
const SKIP_DIRS = new Set(['node_modules', 'target', '.git', '.svelte-kit', 'build', 'dist', '.output']);
const TEXT_EXT = new Set([
	'.rs', '.svelte', '.ts', '.js', '.mjs', '.cjs', '.json', '.toml', '.css', '.html', '.nix',
	'.yml', '.yaml', '.xml', '.desktop', '.md', '.lock', '.txt', '.sh', '.ps1', '.bat', '.svg', '.conf', '.service'
]);

// Ordered, case-sensitive. Fork-owned endpoints first so upstream attribution stays intact elsewhere.
const REPLACEMENTS = [
	['SimoHypers/limusic-android', 'SivMusic/sivmusic-android'],
	['SimoHypers/limusic', 'SivMusic/sivmusic'],
	['simohypers/limusic-android', 'sivmusic/sivmusic-android'],
	['simohypers/limusic', 'sivmusic/sivmusic'],
	['sivmusic%2Fsivmusic', 'sivmusic%2Fsivmusic'],
	['com.sivmusic.desktop', 'com.sivmusic.desktop'],
	['SIVMUSIC_', 'SIVMUSIC_'],
	['SivMusic', 'SivMusic'],
	['sivmusic', 'sivmusic']
];

function walk(dir, out = []) {
	for (const entry of readdirSync(dir, { withFileTypes: true })) {
		if (entry.isDirectory()) {
			if (SKIP_DIRS.has(entry.name)) continue;
			walk(join(dir, entry.name), out);
		} else {
			out.push(join(dir, entry.name));
		}
	}
	return out;
}

function transform(text) {
	let out = text;
	for (const [from, to] of REPLACEMENTS) {
		out = out.split(from).join(to);
	}
	return out;
}

const files = walk(ROOT);
let changed = 0;
for (const file of files) {
	const ext = extname(file).toLowerCase();
	if (!TEXT_EXT.has(ext) && !basename(file).startsWith('.')) continue;
	let buf;
	try {
		buf = readFileSync(file);
	} catch {
		continue;
	}
	// Skip binary-looking files.
	if (buf.includes(0)) continue;
	const text = buf.toString('utf8');
	const next = transform(text);
	if (next !== text) {
		writeFileSync(file, next, 'utf8');
		changed++;
	}
}
console.log(`text rewritten: ${changed} files`);

// Rename paths (deepest first so parents move after children).
function renameTree(dir) {
	for (const entry of readdirSync(dir, { withFileTypes: true })) {
		if (entry.isDirectory() && SKIP_DIRS.has(entry.name)) continue;
		const full = join(dir, entry.name);
		if (entry.isDirectory()) renameTree(full);
	}
	// Rename children of dir that carry the old name.
	for (const entry of readdirSync(dir, { withFileTypes: true })) {
		const lower = entry.name.toLowerCase();
		if (!lower.includes('sivmusic')) continue;
		const renamed = entry.name
			.replaceAll('SivMusic', 'SivMusic')
			.replaceAll('LIMUSIC', 'SIVMUSIC')
			.replaceAll('sivmusic', 'sivmusic');
		if (renamed !== entry.name) {
			renameSync(join(dir, entry.name), join(dir, renamed));
			console.log(`renamed: ${join(dir, entry.name).replace(ROOT + '\\', '')} -> ${renamed}`);
		}
	}
}
renameTree(ROOT);
console.log('done');
