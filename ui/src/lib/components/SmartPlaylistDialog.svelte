<script lang="ts">
	// The smart playlist editor (S6): name, icon, match mode, rule rows, sort, limit, pin, four
	// starter templates and a live preview computed by Rust (`smart_preview`) as the rules change.
	// One dialog for creating and for editing; `playlist` null means new.
	import { untrack } from 'svelte';
	import { HugeiconsIcon } from '@hugeicons/svelte';
	import {
		Add01Icon,
		ArrowDownWideNarrowIcon,
		ClockIcon,
		CompassIcon,
		Delete02Icon,
		DiscIcon,
		MusicNote01Icon,
		RepeatIcon,
		SparklesIcon,
		StarIcon
	} from '@hugeicons/core-free-icons';
	import * as Dialog from '$lib/components/ui/dialog';
	import * as Select from '$lib/components/ui/select';
	import { Button } from '$lib/components/ui/button';
	import { Input } from '$lib/components/ui/input';
	import { Switch } from '$lib/components/ui/switch';
	import * as api from '$lib/api';
	import type {
		SmartCondition,
		SmartPlaylistDto,
		SmartRules,
		SmartSort,
		SmartTracks
	} from '$lib/api';
	import {
		SMART_FIELDS,
		SMART_ICONS,
		SMART_RULES_VERSION,
		SMART_SORTS,
		defaultValue,
		describeRules,
		fieldSpec,
		fromEditorValue,
		opSpec,
		starterTemplates,
		toEditorValue,
		validateRules,
		type StarterTemplate,
		type Translate
	} from '$lib/smartrules';
	import { t, type TranslationKey } from '$lib/i18n.svelte';
	import { loadLibrary, toast } from '$lib/player.svelte';
	import { thumb } from '$lib/thumb';

	let {
		open = $bindable(false),
		playlist = null,
		onSaved,
		onDeleted
	}: {
		open: boolean;
		/** The playlist being edited, or null for a new one. */
		playlist?: SmartPlaylistDto | null;
		onSaved?: (dto: SmartPlaylistDto) => void;
		onDeleted?: (id: number) => void;
	} = $props();

	type Row = { field: string; op: string; value: unknown };

	// Dynamic rule keys (field/op/source/template names) are built at runtime; the translator
	// takes the literal union, so widen it once here for those lookups.
	const tr: Translate = (key, params) => t(key as TranslationKey, params);
	const ICONS: Record<string, typeof SparklesIcon> = {
		sparkles: SparklesIcon,
		repeat: RepeatIcon,
		clock: ClockIcon,
		compass: CompassIcon,
		disc: DiscIcon,
		star: StarIcon
	};
	const LIMIT_NONE = 'none';
	const LIMITS: (number | null)[] = [null, 25, 50, 100, 250, 500, 1000];

	let name = $state('');
	let icon = $state('sparkles');
	let match = $state<'all' | 'any'>('all');
	let rows = $state<Row[]>([]);
	let sort = $state<SmartSort>('plays');
	let limit = $state<number | null>(50);
	let pinned = $state(false);
	let saving = $state(false);
	let deleting = $state(false);
	let confirmDelete = $state(false);

	const templates = $derived(starterTemplates(new Date().getFullYear()));

	function loadRow(c: SmartCondition): Row {
		const spec = opSpec(c.field, c.op);
		if (!spec) {
			const f = SMART_FIELDS[0];
			const o = f.ops[0];
			return { field: f.field, op: o.op, value: defaultValue(o) };
		}
		return { field: c.field, op: c.op, value: toEditorValue(spec, c.value) };
	}

	function storeRow(r: Row): SmartCondition {
		const spec = opSpec(r.field, r.op);
		return { field: r.field, op: r.op, value: spec ? fromEditorValue(spec, r.value) : r.value };
	}

	// Fill the form from `playlist` each time the dialog opens; only `open` is tracked so typing
	// never re-seeds the form.
	$effect(() => {
		if (!open) return;
		untrack(() => {
			const p = playlist;
			name = p?.name ?? '';
			icon = p?.icon && ICONS[p.icon] ? p.icon : 'sparkles';
			match = p?.rules.match === 'any' ? 'any' : 'all';
			rows = (p?.rules.conditions ?? []).map(loadRow);
			sort = p?.sort ?? 'plays';
			limit = p ? p.limit : 50;
			pinned = p?.pinned ?? false;
			confirmDelete = false;
			deleting = false;
			saving = false;
		});
	});

	const exported = $derived<SmartRules>({
		version: SMART_RULES_VERSION,
		match,
		conditions: rows.map((r) => storeRow(r))
	});
	const validation = $derived(validateRules(exported));
	const canSave = $derived(!saving && !deleting && !!name.trim() && validation === null);
	const limitOptions = $derived(
		limit !== null && !LIMITS.includes(limit) ? [...LIMITS, limit] : LIMITS
	);

	// --- live preview: debounced, last request wins --------------------------------------------
	let preview = $state<SmartTracks | null>(null);
	let previewLoading = $state(false);
	let previewFailed = $state(false);
	let previewGen = 0;
	$effect(() => {
		if (!open) return;
		const rules = exported;
		const s = sort;
		const l = limit;
		if (validateRules(rules) !== null) {
			preview = null;
			previewFailed = false;
			previewLoading = false;
			return;
		}
		const mine = ++previewGen;
		previewLoading = true;
		previewFailed = false;
		const timer = setTimeout(async () => {
			try {
				const res = await api.smartPreview(rules, s, l, 5);
				if (mine !== previewGen || !open) return;
				preview = res;
			} catch {
				if (mine !== previewGen || !open) return;
				previewFailed = true;
			} finally {
				if (mine === previewGen) previewLoading = false;
			}
		}, 250);
		return () => {
			clearTimeout(timer);
			previewLoading = false;
		};
	});

	// --- rule row edits --------------------------------------------------------------------------
	function addRow() {
		const f = SMART_FIELDS[0];
		const o = f.ops[0];
		rows = [...rows, { field: f.field, op: o.op, value: defaultValue(o) }];
	}
	function removeRow(i: number) {
		rows = rows.filter((_, k) => k !== i);
	}
	function setField(r: Row, field: string) {
		const spec = fieldSpec(field);
		if (!spec) return;
		const o = spec.ops[0];
		r.field = field;
		r.op = o.op;
		r.value = defaultValue(o);
	}
	function setOp(r: Row, op: string) {
		const next = opSpec(r.field, op);
		if (!next) return;
		const prev = opSpec(r.field, r.op);
		r.op = op;
		if (!prev || prev.value !== next.value) {
			r.value = defaultValue(next);
		} else if (next.value === 'choice' && !next.choices?.includes(String(r.value))) {
			r.value = defaultValue(next);
		}
	}
	const toNum = (raw: string) => {
		const n = Number(raw);
		return Number.isFinite(n) ? n : 0;
	};
	function rangePart(r: Row, key: 'min' | 'max'): string {
		const v = r.value as { min?: unknown; max?: unknown } | null;
		const n = v ? v[key] : '';
		return typeof n === 'number' && Number.isFinite(n) ? String(n) : '';
	}
	function setRangePart(r: Row, key: 'min' | 'max', raw: string) {
		const v = (r.value as { min?: number; max?: number } | null) ?? {};
		r.value = { min: v.min ?? 0, max: v.max ?? 0, [key]: toNum(raw) };
	}
	function numText(r: Row): string {
		return typeof r.value === 'number' && Number.isFinite(r.value) ? String(r.value) : '';
	}

	function applyTemplate(tpl: StarterTemplate) {
		if (!name.trim()) name = tr(tpl.nameKey);
		icon = tpl.icon;
		match = tpl.rules.match;
		sort = tpl.sort;
		limit = tpl.limit;
		rows = tpl.rules.conditions.map((c) => loadRow(c));
	}

	// --- save / delete ---------------------------------------------------------------------------
	async function save() {
		if (!canSave) return;
		saving = true;
		try {
			const dto = await api.smartSave({
				id: playlist?.id ?? null,
				name: name.trim(),
				icon,
				rules: exported,
				sort,
				limit,
				pinned
			});
			toast.success(t('smart.saved'));
			onSaved?.(dto);
			open = false;
			void loadLibrary(true);
		} catch (e) {
			toast.error(String(e));
		} finally {
			saving = false;
		}
	}

	async function remove() {
		if (!playlist || deleting) return;
		deleting = true;
		try {
			await api.smartDelete(playlist.id);
			toast.success(t('smart.deleted'));
			onDeleted?.(playlist.id);
			open = false;
			void loadLibrary(true);
		} catch (e) {
			toast.error(String(e));
		} finally {
			deleting = false;
		}
	}
</script>

<Dialog.Root bind:open>
	<Dialog.Content class="max-h-[88vh] overflow-y-auto sm:max-w-2xl">
		<Dialog.Header>
			<Dialog.Title>{playlist ? t('smart.edit_rules') : t('smart.new_title')}</Dialog.Title>
			<Dialog.Description>{t('smart.dialog_desc')}</Dialog.Description>
		</Dialog.Header>
		<form
			class="flex flex-col gap-4"
			onsubmit={(e) => {
				e.preventDefault();
				void save();
			}}
		>
			<!-- Name + icon -->
			<div class="flex flex-col gap-2">
				<div class="flex items-center gap-2">
					<Input
						bind:value={name}
						placeholder={t('smart.name_placeholder')}
						aria-label={t('smart.name_label')}
						autofocus
					/>
				</div>
				<div class="flex items-center gap-1.5" role="group" aria-label={t('smart.icon_label')}>
					{#each SMART_ICONS as key (key)}
						<button
							type="button"
							aria-pressed={icon === key}
							aria-label={key}
							onclick={() => (icon = key)}
							class="flex h-8 w-8 cursor-pointer items-center justify-center rounded-full border transition-colors {icon ===
							key
								? 'border-primary bg-primary/15 text-primary'
								: 'border-border text-muted-foreground hover:bg-muted hover:text-foreground'}"
						>
							<HugeiconsIcon icon={ICONS[key]} class="h-4 w-4" />
						</button>
					{/each}
				</div>
			</div>

			<!-- Starter templates -->
			<div class="flex flex-col gap-1.5">
				<span class="text-[11px] font-semibold uppercase tracking-[0.08em] text-muted-foreground">
					{t('smart.templates_label')}
				</span>
				<div class="flex flex-wrap gap-1.5">
					{#each templates as tpl (tpl.key)}
						<button
							type="button"
							onclick={() => applyTemplate(tpl)}
							class="cursor-pointer rounded-full border border-border px-3 py-1 text-xs font-medium text-foreground/80 transition-colors hover:border-primary/50 hover:bg-primary/10 hover:text-primary"
						>
							{tr(tpl.nameKey)}
						</button>
					{/each}
				</div>
			</div>

			<!-- Match mode + rules -->
			<div class="flex flex-col gap-2">
				<div class="flex items-center justify-between gap-2">
					<Select.Root
						type="single"
						value={match}
						onValueChange={(v) => (match = v === 'any' ? 'any' : 'all')}
					>
						<Select.Trigger class="h-8" aria-label={t('smart.match_label')}>
							<span class="flex-1 truncate text-left">
								{match === 'any' ? t('smart.match_any') : t('smart.match_all')}
							</span>
						</Select.Trigger>
						<Select.Content>
							<Select.Item value="all" label={t('smart.match_all')}>{t('smart.match_all')}</Select.Item>
							<Select.Item value="any" label={t('smart.match_any')}>{t('smart.match_any')}</Select.Item>
						</Select.Content>
					</Select.Root>
					<Button type="button" variant="outline" size="sm" class="gap-1.5" onclick={addRow}>
						<HugeiconsIcon icon={Add01Icon} class="h-3.5 w-3.5" />
						{t('smart.add_rule')}
					</Button>
				</div>

				{#if !rows.length}
					<p class="rounded-xl border border-dashed px-3 py-3 text-xs text-muted-foreground">
						{t('smart.no_rules')}
					</p>
				{/if}

				{#each rows as r, i (i)}
					{@const spec = opSpec(r.field, r.op)}
					<div class="flex flex-wrap items-center gap-2 rounded-xl border bg-card/50 p-2" data-smart-rule>
						<Select.Root
							type="single"
							value={r.field}
							onValueChange={(v) => setField(r, String(v))}
						>
							<Select.Trigger class="h-8 w-36" aria-label={t('smart.field_label')}>
								<span class="flex-1 truncate text-left">{tr(`smart.field.${r.field}`)}</span>
							</Select.Trigger>
							<Select.Content>
								{#each SMART_FIELDS as f (f.field)}
									<Select.Item value={f.field} label={tr(`smart.field.${f.field}`)}>
										{tr(`smart.field.${f.field}`)}
									</Select.Item>
								{/each}
							</Select.Content>
						</Select.Root>
						{#if spec}
							<Select.Root type="single" value={r.op} onValueChange={(v) => setOp(r, String(v))}>
								<Select.Trigger class="h-8 w-32" aria-label={t('smart.op_label')}>
									<span class="flex-1 truncate text-left">{tr(`smart.op.${r.op}`)}</span>
								</Select.Trigger>
								<Select.Content>
									{#each fieldSpec(r.field)?.ops ?? [] as o (o.op)}
										<Select.Item value={o.op} label={tr(`smart.op.${o.op}`)}>
											{tr(`smart.op.${o.op}`)}
										</Select.Item>
									{/each}
								</Select.Content>
							</Select.Root>

							{#if spec.value === 'text'}
								<Input
									class="h-8 min-w-36 flex-1"
									value={typeof r.value === 'string' ? r.value : ''}
									oninput={(e) => (r.value = e.currentTarget.value)}
									placeholder={t('smart.value_label')}
									aria-label={t('smart.value_label')}
								/>
							{:else if spec.value === 'number'}
								<Input
									type="number"
									min="0"
									class="h-8 w-24"
									value={numText(r)}
									oninput={(e) => (r.value = toNum(e.currentTarget.value))}
									aria-label={t('smart.value_label')}
								/>
								{#if r.field === 'lastPlayed'}
									<span class="text-xs text-muted-foreground">{t('smart.unit.days')}</span>
								{:else if r.field === 'minutesListened'}
									<span class="text-xs text-muted-foreground">{t('smart.unit.minutes')}</span>
								{/if}
							{:else if spec.value === 'range'}
								<Input
									type="number"
									min="0"
									class="h-8 w-20"
									value={rangePart(r, 'min')}
									oninput={(e) => setRangePart(r, 'min', e.currentTarget.value)}
									aria-label={t('smart.min_label')}
								/>
								<span class="text-xs text-muted-foreground">–</span>
								<Input
									type="number"
									min="0"
									class="h-8 w-20"
									value={rangePart(r, 'max')}
									oninput={(e) => setRangePart(r, 'max', e.currentTarget.value)}
									aria-label={t('smart.max_label')}
								/>
								{#if spec.unit === 'minutes'}
									<span class="text-xs text-muted-foreground">{t('smart.unit.minutes')}</span>
								{/if}
							{:else if spec.value === 'choice'}
								<Select.Root
									type="single"
									value={String(r.value ?? '')}
									onValueChange={(v) => (r.value = String(v))}
								>
									<Select.Trigger class="h-8 w-32" aria-label={t('smart.value_label')}>
										<span class="flex-1 truncate text-left">
											{tr(`smart.source.${String(r.value ?? '')}`)}
										</span>
									</Select.Trigger>
									<Select.Content>
										{#each spec.choices ?? [] as c (c)}
											<Select.Item value={c} label={tr(`smart.source.${c}`)}>
												{tr(`smart.source.${c}`)}
											</Select.Item>
										{/each}
									</Select.Content>
								</Select.Root>
							{/if}
						{/if}
						<Button
							type="button"
							variant="ghost"
							size="icon-sm"
							class="ml-auto text-muted-foreground hover:text-destructive"
							aria-label={t('smart.remove_rule')}
							onclick={() => removeRow(i)}
						>
							<HugeiconsIcon icon={Delete02Icon} class="h-4 w-4" />
						</Button>
					</div>
				{/each}

				{#if rows.length && validation}
					<p class="text-xs text-destructive" role="alert">{validation}</p>
				{:else if rows.length}
					<p class="px-1 text-xs text-muted-foreground">{describeRules(exported, tr)}</p>
				{/if}
			</div>

			<!-- Sort, limit, pin -->
			<div class="flex flex-wrap items-center gap-2">
				<Select.Root type="single" value={sort} onValueChange={(v) => (sort = v as SmartSort)}>
					<Select.Trigger class="h-8 w-40" aria-label={t('smart.sort_label')}>
						<span class="flex items-center gap-1.5">
							<HugeiconsIcon icon={ArrowDownWideNarrowIcon} class="h-3.5 w-3.5 shrink-0" />
							<span class="truncate">{t(`smart.sort.${sort}`)}</span>
						</span>
					</Select.Trigger>
					<Select.Content>
						{#each SMART_SORTS as s (s)}
							<Select.Item value={s} label={t(`smart.sort.${s}`)}>{t(`smart.sort.${s}`)}</Select.Item>
						{/each}
					</Select.Content>
				</Select.Root>
				<Select.Root
					type="single"
					value={limit === null ? LIMIT_NONE : String(limit)}
					onValueChange={(v) => (limit = v === LIMIT_NONE ? null : Number(v))}
				>
					<Select.Trigger class="h-8 w-36" aria-label={t('smart.limit_label')}>
						<span class="flex-1 truncate text-left">
							{limit === null ? t('smart.limit_none') : t('smart.songs_count', { count: limit })}
						</span>
					</Select.Trigger>
					<Select.Content>
						{#each limitOptions as l (l === null ? LIMIT_NONE : l)}
							<Select.Item
								value={l === null ? LIMIT_NONE : String(l)}
								label={l === null ? t('smart.limit_none') : t('smart.songs_count', { count: l })}
							>
								{l === null ? t('smart.limit_none') : t('smart.songs_count', { count: l })}
							</Select.Item>
						{/each}
					</Select.Content>
				</Select.Root>
				<label class="flex cursor-pointer items-center gap-2 text-sm">
					<Switch bind:checked={pinned} aria-label={t('smart.pinned_label')} />
					<span>{t('smart.pinned_label')}</span>
				</label>
			</div>

			<!-- Live preview -->
			<div class="rounded-2xl border bg-card/40 p-3">
				<div class="mb-2 flex items-center justify-between gap-2">
					<span class="text-[11px] font-semibold uppercase tracking-[0.08em] text-muted-foreground">
						{t('smart.preview_label')}
					</span>
					{#if previewLoading}
						<span class="text-xs text-muted-foreground">{t('smart.preview_loading')}</span>
					{:else if preview}
						<span class="text-xs text-muted-foreground">
							{preview.total === 1
								? t('smart.preview_count_one')
								: t('smart.preview_count', { count: preview.total })}
						</span>
					{/if}
				</div>
				{#if previewFailed}
					<p class="text-xs text-muted-foreground">{t('smart.preview_failed')}</p>
				{:else if preview && preview.items.length}
					<ul class="flex flex-col">
						{#each preview.items as song, i (song.video_id + ':' + i)}
							<li class="flex min-w-0 items-center gap-2.5 py-1">
								<span class="w-4 shrink-0 text-right text-xs tabular-nums text-muted-foreground">
									{i + 1}
								</span>
								<div class="h-8 w-8 shrink-0 overflow-hidden rounded-md bg-muted">
									{#if song.thumbnail}
										<img src={thumb(song.thumbnail, 64)} alt="" class="h-full w-full object-cover" />
									{:else}
										<div class="flex h-full w-full items-center justify-center text-muted-foreground/40">
											<HugeiconsIcon icon={MusicNote01Icon} class="h-4 w-4" />
										</div>
									{/if}
								</div>
								<div class="min-w-0 flex-1">
									<div class="truncate text-sm font-medium">{song.title}</div>
									<div class="truncate text-xs text-muted-foreground">{song.artists}</div>
								</div>
							</li>
						{/each}
					</ul>
					{#if preview.total > preview.items.length}
						<p class="mt-1 px-1 text-xs text-muted-foreground">
							{t('smart.preview_more', { count: preview.total - preview.items.length })}
						</p>
					{/if}
				{:else if preview}
					<p class="text-xs text-muted-foreground">{t('smart.preview_empty')}</p>
				{/if}
			</div>

			{#if playlist && confirmDelete}
				<div class="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-destructive/40 bg-destructive/5 px-3 py-2.5">
					<span class="text-sm font-medium">{t('smart.delete_title')}</span>
					<div class="flex items-center gap-1.5">
						<Button
							type="button"
							variant="outline"
							size="sm"
							disabled={deleting}
							onclick={() => (confirmDelete = false)}
						>
							{t('common.cancel')}
						</Button>
						<Button type="button" variant="destructive" size="sm" disabled={deleting} onclick={remove}>
							{deleting ? t('common.loading') : t('smart.delete_confirm')}
						</Button>
					</div>
				</div>
			{/if}

			<Dialog.Footer>
				{#if playlist}
					<Button
						type="button"
						variant="ghost"
						class="mr-auto gap-1.5 text-destructive hover:bg-destructive/10 hover:text-destructive"
						disabled={deleting || saving}
						onclick={() => (confirmDelete = true)}
					>
						<HugeiconsIcon icon={Delete02Icon} class="h-4 w-4" />
						{t('smart.delete_confirm')}
					</Button>
				{/if}
				<Button type="button" variant="outline" onclick={() => (open = false)} disabled={saving}>
					{t('common.cancel')}
				</Button>
				<Button type="submit" disabled={!canSave}>
					{saving ? t('smart.saving') : t('smart.save')}
				</Button>
			</Dialog.Footer>
		</form>
	</Dialog.Content>
</Dialog.Root>
