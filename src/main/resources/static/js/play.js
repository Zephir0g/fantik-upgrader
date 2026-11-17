/*
 * Страница апгрейдера. Браузер только показывает и собирает выбор игрока: цены, шанс и результат
 * вращения считает сервер. Шанс здесь дублируется лишь для мгновенной подсказки, а стрелка рулетки
 * останавливается ровно там, куда указывает присланный сервером бросок (roll).
 */
(() => {
	'use strict';

	const { money, escapeHtml: esc, image, api, toast, cardHtml, renderHud, showEnd } = window.Fantik;
	const $ = id => document.getElementById(id);

	const RING = 2 * Math.PI * 124;            // длина окружности рулетки в единицах viewBox
	const MULTIPLIERS = [1.5, 2, 3, 5];
	const PAGE_SIZE = 36;
	const MAX_LIVE_PAGES = 5;                  // столько страниц витрины перечитывается при обновлении цен
	const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

	const S = {
		state: null,            // последнее состояние с сервера
		selected: new Set(),    // id выбранных предметов: ставка, продажа или дробление
		balancePart: 0,         // сколько добавлено в ставку с баланса
		target: null,           // выбранная цель
		targets: [],
		targetsTotal: 0,
		targetsPage: 0,
		targetsPages: 0,
		targetsSeq: 0,          // защита от ответов, пришедших не по порядку
		filter: { q: '', min: '', max: '', category: '', sort: 'asc', reachable: true },
		activeMult: null,
		splitOpen: false,       // раскрыт ли выбор числа частей для дробления
		spinning: false,
		pendingRefresh: false,
		outcome: null,          // результат последнего вращения, пока игрок ничего не поменял
		needleAngle: 0,
		lastPrices: new Map(),  // для подсветки изменившихся цен
		freshItemIds: new Set(),// только что полученные скины — появляются с анимацией
	};

	// ---------------------------------------------------------------- утилиты

	const run = () => S.state.run;
	const rules = () => S.state.rules;
	const round2 = value => Math.round(value * 100) / 100;
	const clamp = (value, lo, hi) => Math.min(hi, Math.max(lo, value));
	const pct = (fraction, digits = 2) => `${(fraction * 100).toFixed(digits)}%`;
	const tidy = value => String(Number(value.toFixed(2)));

	const stakeItems = () => S.state.inventory.filter(item => S.selected.has(item.id));
	const stakeValue = () => round2(stakeItems().reduce((sum, item) => sum + item.price, 0) + S.balancePart);

	/** Та же формула, что в UpgradeMath на сервере: доля ставки в цене цели минус комиссия, округление вниз. */
	function chanceFor(price) {
		const stake = stakeValue();
		if (!(stake > 0) || !(price > 0)) {
			return 0;
		}
		return Math.floor(stake * (1 - run().houseEdge) / price * 1e6 + 1e-6) / 1e6;
	}

	function verdictFor(chance) {
		if (!(stakeValue() > 0)) {
			return 'none';
		}
		if (chance > rules().maxChance) {
			return 'high';
		}
		return chance < rules().minChance ? 'low' : 'ok';
	}

	function chanceLabel(chance, verdict) {
		if (verdict === 'high') {
			return `>${tidy(rules().maxChance * 100)}%`;
		}
		if (verdict === 'low') {
			return `<${tidy(rules().minChance * 100)}%`;
		}
		return pct(chance, chance < 0.1 ? 2 : 1);
	}

	/** Диапазон цен целей, на которые текущей ставкой вообще можно замахнуться. */
	function reachableRange() {
		const stake = stakeValue();
		if (!(stake > 0)) {
			return null;
		}
		const effective = stake * (1 - run().houseEdge);
		return {
			min: Math.ceil(effective / rules().maxChance * 100) / 100,
			max: Math.floor(effective / rules().minChance * 100) / 100,
		};
	}

	/** Класс подсветки, если цена изменилась с прошлой отрисовки. */
	function priceTick(key, price) {
		const previous = S.lastPrices.get(key);
		S.lastPrices.set(key, price);
		if (previous == null || previous === price) {
			return '';
		}
		return price > previous ? ' tick-up' : ' tick-down';
	}

	// ---------------------------------------------------------------- отрисовка

	function renderInventory() {
		const inventory = S.state.inventory;
		const alive = new Set(inventory.map(item => item.id));
		[...S.selected].filter(id => !alive.has(id)).forEach(id => S.selected.delete(id));

		$('invCount').textContent = inventory.length;
		$('invValue').textContent = money(run().inventoryValue);
		const box = $('inventory');
		if (!inventory.length) {
			box.innerHTML = `<p class="empty">Скинов нет.${run().balance > 0 ? ' Ставь с баланса — поле под рулеткой.' : ''}</p>`;
			return;
		}
		box.innerHTML = inventory.map(item => cardHtml(item, {
			attrs: `data-id="${item.id}" aria-pressed="${S.selected.has(item.id)}"`,
			extraClass: (S.selected.has(item.id) ? ' is-selected' : '')
				+ (S.freshItemIds.has(item.id) ? ' is-new' : '')
				+ priceTick(`i${item.id}`, item.price),
		})).join('');
		S.freshItemIds = new Set();
	}

	/** Кнопки над инвентарём: снять выбор, продать, раздробить — и раскрывающийся выбор числа частей. */
	function renderSelectionTools() {
		const items = stakeItems();
		const count = items.length;
		$('sellBtn').disabled = count === 0 || S.spinning;
		$('sellBtn').textContent = count ? `Продать выбранное (${count})` : 'Продать выбранное';
		$('selectNone').disabled = count === 0;

		const splitButton = $('splitBtn');
		splitButton.disabled = count === 0 || S.spinning;
		if (splitButton.disabled) {
			S.splitOpen = false;
		}
		splitButton.setAttribute('aria-expanded', String(S.splitOpen));
		$('splitRow').hidden = !S.splitOpen;
		if (!S.splitOpen) {
			return;
		}
		// Дробить можно, только если часть самого дешёвого из выбранных скинов не выйдет копеечной
		const cheapest = Math.min(...items.map(item => item.price));
		$('splitChips').innerHTML = rules().splitParts.map(parts => {
			const piece = Math.floor(cheapest / parts * 100) / 100;
			const allowed = piece >= rules().splitMinPiece;
			const price = count === 1 ? `<small>по ≈ ${money(piece)}</small>` : '';
			return `<button type="button" class="chip" data-parts="${parts}"${allowed ? '' : ' disabled'}>на ${parts}${price}</button>`;
		}).join('');
		$('splitHint').textContent = count === 1
			? 'Скин обменяется на случайные скины примерно такой цены. Недобранная разница упадёт на баланс — капитал не изменится.'
			: `Каждый из выбранных скинов (${count}) обменяется на несколько случайных подешевле. Капитал не изменится.`;
	}

	function renderBalanceRow() {
		const balance = run().balance;
		S.balancePart = clamp(S.balancePart, 0, balance);
		$('balanceRow').hidden = !(balance > 0);
		const input = $('balanceInput');
		input.max = balance;
		if (document.activeElement !== input) {
			input.value = S.balancePart ? S.balancePart.toFixed(2) : '';
		}
		input.placeholder = `до ${money(balance)}`;
	}

	function renderStakeSlot() {
		const slot = $('stakeSlot');
		const items = stakeItems();
		const filled = items.length > 0 || S.balancePart > 0;
		slot.classList.toggle('is-filled', filled);
		if (!filled) {
			slot.innerHTML = '<span class="slot__hint">Ставка<br>выбери скины слева</span>';
			return;
		}
		const thumbs = items.slice(0, 3)
			.map(item => `<img src="${esc(image(item.image, '200fx150f'))}" alt="">`).join('');
		const more = items.length > 3 ? `<span class="slot__more">+${items.length - 3}</span>` : '';
		let name;
		if (items.length === 1) {
			name = [items[0].title, items[0].subtitle].filter(Boolean).join(' | ');
		}
		else if (items.length > 1) {
			name = `Предметов: ${items.length}`;
		}
		else {
			name = 'С баланса';
		}
		if (items.length && S.balancePart > 0) {
			name += ` + ${money(S.balancePart)}`;
		}
		slot.innerHTML = `<div class="slot__thumbs">${thumbs || '<span class="slot__cash">💵</span>'}${more}</div>
			<div class="slot__name">${esc(name)}</div>
			<div class="slot__price">${money(stakeValue())}</div>`;
	}

	function renderTargetSlot() {
		const slot = $('targetSlot');
		slot.classList.toggle('is-filled', !!S.target);
		if (!S.target) {
			slot.innerHTML = '<span class="slot__hint">Цель<br>выбери скин справа</span>';
			return;
		}
		const t = S.target;
		slot.innerHTML = `<div class="slot__thumbs"><img src="${esc(image(t.image, '200fx150f'))}" alt=""></div>
			<div class="slot__name">${esc([t.title, t.subtitle].filter(Boolean).join(' | '))}${t.wear ? ` (${esc(t.wear)})` : ''}</div>
			<div class="slot__price">${money(t.price)}</div>`;
	}

	/**
	 * Рисует сектор выигрыша. Он всегда симметричен относительно верхней точки колеса:
	 * поворот на -90° ставит начало дуги наверх, ещё полсектора назад — центрирует её.
	 */
	function setArc(chance) {
		const share = clamp(chance, 0, 1);
		const arc = $('wheelWin');
		arc.style.strokeDasharray = `${share * RING} ${RING}`;
		arc.style.transform = `rotate(${-90 - share * 180}deg)`;
	}

	function renderWheel() {
		const wheel = $('wheel');
		const hint = $('spinHint');
		const button = $('spinBtn');
		wheel.classList.remove('is-win', 'is-lose', 'is-invalid');
		hint.classList.remove('is-warn');

		if (S.outcome) {
			// Результат остаётся на экране, пока игрок не начнёт собирать следующую ставку
			wheel.classList.add(S.outcome.success ? 'is-win' : 'is-lose');
			setArc(S.outcome.chance);
			$('wheelChance').textContent = S.outcome.success ? 'ЗАШЛО' : 'МИМО';
			$('wheelMult').textContent = `выпало ${(S.outcome.roll * 100).toFixed(2)} · нужно меньше ${(S.outcome.chance * 100).toFixed(2)}`;
			hint.textContent = S.outcome.success
				? `${S.outcome.target.title} | ${S.outcome.target.subtitle} уже в инвентаре`
				: 'Ставка сгорела. Собирай следующую';
			button.disabled = true;
			return;
		}

		const stake = stakeValue();
		const items = stakeItems();
		let warn = '';
		if (!(stake > 0)) {
			warn = S.target ? 'Теперь выбери, что ставишь' : 'Выбери ставку слева и цель справа';
		}
		else if (!S.target) {
			warn = 'Выбери цель справа или нажми множитель';
		}
		if (!S.target || !(stake > 0)) {
			setArc(0);
			$('wheelChance').textContent = '—';
			$('wheelMult').textContent = 'ставка → цель';
			hint.textContent = warn;
			button.disabled = true;
			return;
		}

		const chance = chanceFor(S.target.price);
		const verdict = verdictFor(chance);
		setArc(chance);
		$('wheelChance').textContent = pct(chance, chance < 0.1 ? 2 : 1);
		$('wheelMult').textContent = `×${(S.target.price / stake).toFixed(2)} к ставке`;
		if (items.length > rules().maxStakeItems) {
			warn = `В одну ставку помещается не больше ${rules().maxStakeItems} предметов`;
		}
		else if (verdict === 'high') {
			warn = `Шанс выше ${tidy(rules().maxChance * 100)}% — возьми цель подороже`;
		}
		else if (verdict === 'low') {
			warn = `Шанс ниже ${tidy(rules().minChance * 100)}% — цель слишком жирная для такой ставки`;
		}
		wheel.classList.toggle('is-invalid', !!warn);
		hint.classList.toggle('is-warn', !!warn);
		hint.textContent = warn || `Ставишь ${money(stake)} — можешь забрать ${money(S.target.price)}`;
		button.disabled = !!warn || S.spinning;
	}

	/** Кнопка покупки выбранной цели: активна, когда на балансе хватает на её цену. */
	function renderBuy() {
		const button = $('buyBtn');
		if (!S.target) {
			button.disabled = true;
			button.textContent = 'Купить с баланса';
			button.title = 'Выбери скин справа';
			return;
		}
		const missing = round2(S.target.price - run().balance);
		button.textContent = `Купить за ${money(S.target.price)}`;
		button.disabled = missing > 0 || S.spinning || !run().active;
		button.title = missing > 0
			? `На балансе не хватает ${money(missing)} — продай что-нибудь из инвентаря`
			: 'Скин сразу попадёт в инвентарь, без рулетки';
	}

	function renderMultipliers() {
		$('mults').innerHTML = MULTIPLIERS
			.map(m => `<button type="button" class="chip${S.activeMult === m ? ' is-active' : ''}" data-mult="${m}">×${m}</button>`)
			.join('');
	}

	function renderTargets() {
		const box = $('targets');
		$('targetsTotal').textContent = S.targetsTotal ? `${S.targetsTotal.toLocaleString('ru-RU')} шт.` : '';
		if (!S.targets.length) {
			box.innerHTML = `<p class="empty">${S.state.feed.ready
				? 'Под такие условия скинов нет. Ослабь фильтры или измени ставку.'
				: 'Цены ещё загружаются — витрина появится через несколько секунд.'}</p>`;
		}
		else {
			box.innerHTML = S.targets.map((target, index) => cardHtml(target, {
				attrs: `data-index="${index}"`,
				extraClass: priceTick(`t${target.name}`, target.price),
				chance: true,
			})).join('');
		}
		$('moreBtn').hidden = S.targetsPage + 1 >= S.targetsPages;
		updateTargetBadges();
	}

	/** Обновляет шансы и выделение на уже нарисованных карточках, не трогая картинки. */
	function updateTargetBadges() {
		document.querySelectorAll('#targets .skin').forEach(card => {
			const target = S.targets[Number(card.dataset.index)];
			if (!target) {
				return;
			}
			const chance = chanceFor(target.price);
			const verdict = verdictFor(chance);
			card.classList.toggle('is-dim', verdict === 'high' || verdict === 'low');
			card.classList.toggle('is-selected', !!S.target && S.target.name === target.name);
			const badge = card.querySelector('.skin__chance');
			badge.hidden = verdict === 'none';
			badge.textContent = verdict === 'none' ? '' : chanceLabel(chance, verdict);
		});
	}

	function renderHistory() {
		const history = S.state.history;
		const box = $('history');
		if (!history.length) {
			box.innerHTML = '<p class="empty">Пока ни одного вращения</p>';
			return;
		}
		box.innerHTML = history.map(shot => {
			const name = [shot.targetTitle, shot.targetSubtitle].filter(Boolean).join(' | ');
			return `<div class="shot${shot.success ? ' is-win' : ''}" title="${esc(shot.stakeLabel)} → ${esc(shot.targetName)}">
				<img loading="lazy" src="${esc(image(shot.targetImage, '128fx96f'))}" alt="">
				<div><b>${shot.success ? '✓' : '✕'} ${esc(name)}</b>
				<span>${money(shot.stake)} → ${money(shot.targetPrice)} · шанс ${pct(shot.chance, shot.chance < 0.1 ? 2 : 1)}</span></div>
			</div>`;
		}).join('');
	}

	function applyState(state, { endDelay = 0 } = {}) {
		S.state = state;
		renderHud(state.run);
		renderInventory();
		renderSelectionTools();
		renderBalanceRow();
		renderStakeSlot();
		renderTargetSlot();
		renderWheel();
		renderHistory();
		renderBuy();
		updateTargetBadges();
		if (!state.run.active) {
			setTimeout(() => showEnd(state.run), endDelay);
		}
	}

	// ---------------------------------------------------------------- витрина целей

	function targetParams(page) {
		const f = S.filter;
		let min = f.min !== '' ? Number(f.min) : null;
		let max = f.max !== '' ? Number(f.max) : null;
		const range = f.reachable ? reachableRange() : null;
		if (range) {
			min = min == null ? range.min : Math.max(min, range.min);
			max = max == null ? range.max : Math.min(max, range.max);
		}
		const params = new URLSearchParams({ sort: f.sort, page, size: PAGE_SIZE });
		if (f.q) {
			params.set('q', f.q);
		}
		if (f.category) {
			params.set('category', f.category);
		}
		if (min != null && Number.isFinite(min)) {
			params.set('min', min.toFixed(2));
		}
		if (max != null && Number.isFinite(max)) {
			params.set('max', max.toFixed(2));
		}
		return params;
	}

	/** Загружает первую страницу витрины (или следующую, если append) с учётом фильтров и ставки. */
	async function loadTargets({ append = false } = {}) {
		const seq = ++S.targetsSeq;
		try {
			const data = await api(`/api/market/targets?${targetParams(append ? S.targetsPage + 1 : 0)}`);
			if (seq !== S.targetsSeq) {
				return;
			}
			S.targets = append ? S.targets.concat(data.items) : data.items;
			S.targetsTotal = data.total;
			S.targetsPage = data.page;
			S.targetsPages = data.pages;
			renderTargets();
		}
		catch (e) {
			toast(e.message, 'bad');
		}
	}

	/** Перечитывает уже открытые страницы витрины после обновления цен, сохраняя глубину прокрутки. */
	async function reloadTargetsLive() {
		const seq = ++S.targetsSeq;
		const pages = Math.min(S.targetsPage + 1, MAX_LIVE_PAGES);
		const results = await Promise.all(
			Array.from({ length: pages }, (_, page) => api(`/api/market/targets?${targetParams(page)}`)));
		if (seq !== S.targetsSeq) {
			return;
		}
		const last = results[results.length - 1];
		const scroll = $('targets').scrollTop;
		S.targets = results.flatMap(result => result.items);
		S.targetsTotal = last.total;
		S.targetsPage = last.page;
		S.targetsPages = last.pages;
		renderTargets();
		$('targets').scrollTop = scroll;
	}

	let targetsTimer = null;
	function scheduleTargets() {
		clearTimeout(targetsTimer);
		targetsTimer = setTimeout(() => loadTargets(), 280);
	}

	function selectTarget(target) {
		S.target = target;
		S.outcome = null;
		renderTargetSlot();
		renderWheel();
		renderBuy();
		updateTargetBadges();
	}

	/** Быстрый выбор: ближайший скин дороже ставки в k раз. */
	async function applyMultiplier(raw) {
		if (S.spinning) {
			return;
		}
		const stake = stakeValue();
		if (!(stake > 0)) {
			toast('Сначала выбери, что ставишь');
			return;
		}
		S.activeMult = Number(raw);
		S.filter.max = '';
		S.filter.min = (stake * S.activeMult).toFixed(2);
		S.filter.sort = 'asc';
		syncFilterInputs();
		renderMultipliers();
		await loadTargets();
		const pick = S.targets.find(target => verdictFor(chanceFor(target.price)) === 'ok');
		if (pick) {
			selectTarget(pick);
		}
		else {
			toast('Под такой множитель скинов не нашлось');
		}
	}

	function syncFilterInputs() {
		$('fSearch').value = S.filter.q;
		$('fMin').value = S.filter.min;
		$('fMax').value = S.filter.max;
		$('fCategory').value = S.filter.category;
		$('fReachable').checked = S.filter.reachable;
		$('fSort').textContent = S.filter.sort === 'asc' ? 'Сначала дешёвые' : 'Сначала дорогие';
	}

	// ---------------------------------------------------------------- действия игрока

	function stakeChanged() {
		S.outcome = null;
		if (S.activeMult != null) {
			// Множитель привязан к ставке: поменялась ставка — сдвигается и нижняя граница цены
			const stake = stakeValue();
			S.filter.min = stake > 0 ? (stake * S.activeMult).toFixed(2) : '';
			$('fMin').value = S.filter.min;
		}
		renderSelectionTools();
		renderStakeSlot();
		renderWheel();
		updateTargetBadges();
		scheduleTargets();
	}

	function clearMultiplier() {
		if (S.activeMult != null) {
			S.activeMult = null;
			renderMultipliers();
		}
	}

	async function sellSelected() {
		const items = stakeItems();
		if (!items.length || S.spinning) {
			return;
		}
		const total = round2(items.reduce((sum, item) => sum + item.price, 0));
		if (!window.confirm(`Продать предметов: ${items.length} за ${money(total)}? Сумма упадёт на баланс.`)) {
			return;
		}
		try {
			const state = await api('/api/game/sell', {
				method: 'POST',
				body: JSON.stringify({ itemIds: items.map(item => item.id) }),
			});
			S.selected.clear();
			S.outcome = null;
			applyState(state);
			scheduleTargets();
			toast(`На баланс зачислено ${money(total)}`, 'good');
		}
		catch (e) {
			toast(e.message, 'bad');
			refreshLive();
		}
	}

	/** Покупка выбранной цели с баланса по рыночной цене — без рулетки. */
	async function buyTarget() {
		if (!S.target || S.spinning) {
			return;
		}
		const target = S.target;
		try {
			const result = await api('/api/game/buy', {
				method: 'POST',
				body: JSON.stringify({ target: target.name, expectedPrice: target.price }),
			});
			S.outcome = null;
			S.freshItemIds = new Set([result.itemId]);
			applyState(result.state);
			toast(`Куплено: ${target.title} | ${target.subtitle} за ${money(result.price)}`, 'good');
		}
		catch (e) {
			toast(e.message, 'bad');
			refreshLive();
		}
	}

	/** Дробление: каждый выбранный скин меняется на parts случайных скинов подешевле. */
	async function splitSelected(parts) {
		const items = stakeItems();
		if (!items.length || S.spinning) {
			return;
		}
		try {
			const result = await api('/api/game/split', {
				method: 'POST',
				body: JSON.stringify({ itemIds: items.map(item => item.id), parts }),
			});
			S.selected.clear();
			S.splitOpen = false;
			S.outcome = null;
			S.freshItemIds = new Set(result.newItemIds);
			applyState(result.state);
			scheduleTargets();
			toast(`Раздроблено: новых скинов — ${result.newItemIds.length}`
				+ (result.toBalance > 0 ? `, на баланс ${money(result.toBalance)}` : ''), 'good');
		}
		catch (e) {
			toast(e.message, 'bad');
			refreshLive();
		}
	}

	/**
	 * Крутит стрелку до места, заданного броском сервера. Сектор выигрыша центрирован наверху и
	 * занимает от -chance/2 до +chance/2 оборота, поэтому бросок сдвигается на полсектора назад:
	 * выигрышные броски (roll < chance) попадают ровно в сектор, остальные — мимо.
	 */
	function animateNeedle(roll, chance) {
		return new Promise(resolve => {
			const fast = $('fastSpin').checked || reducedMotion;
			const duration = fast ? 900 : 5200;
			const turns = fast ? 2 : 6;
			// Стрелка всегда крутится вперёд: добиваем до целого оборота и добавляем новые
			S.needleAngle = Math.ceil(S.needleAngle / 360) * 360 + turns * 360 + (roll - chance / 2) * 360;
			const needle = $('wheelNeedle');
			needle.style.transition = `transform ${duration}ms cubic-bezier(0.16, 0.72, 0.12, 1)`;
			needle.style.transform = `rotate(${S.needleAngle}deg)`;
			setTimeout(resolve, duration + 120);
		});
	}

	async function spin() {
		if (S.spinning || !S.target || !(stakeValue() > 0)) {
			return;
		}
		S.spinning = true;
		S.outcome = null;
		S.splitOpen = false;
		$('spinBtn').disabled = true;
		renderSelectionTools();
		renderBuy();

		let result;
		try {
			result = await api('/api/game/upgrade', {
				method: 'POST',
				body: JSON.stringify({
					itemIds: [...S.selected],
					balanceAmount: S.balancePart,
					target: S.target.name,
					expectedChance: chanceFor(S.target.price),
				}),
			});
		}
		catch (e) {
			S.spinning = false;
			renderBuy();
			toast(e.message, 'bad');
			await refreshLive();
			return;
		}

		// Сектор рисуем по шансу, который реально применил сервер
		$('wheel').classList.remove('is-win', 'is-lose', 'is-invalid');
		setArc(result.chance);
		$('wheelChance').textContent = pct(result.chance, result.chance < 0.1 ? 2 : 1);
		$('wheelMult').textContent = 'крутим…';
		$('spinHint').textContent = '';
		await animateNeedle(result.roll, result.chance);

		S.spinning = false;
		S.outcome = result;
		S.selected.clear();
		S.balancePart = 0;
		S.freshItemIds = new Set(result.wonItemId ? [result.wonItemId] : []);
		if (result.success) {
			S.target = null;
		}
		applyState(result.state, { endDelay: 1300 });
		toast(result.success
			? `Зашло! ${result.target.title} | ${result.target.subtitle} за ${money(result.target.price)}`
			: `Мимо. Сгорело ${money(result.stake)}`, result.success ? 'good' : 'bad');

		if (S.pendingRefresh) {
			S.pendingRefresh = false;
			refreshLive();
		}
		else {
			scheduleTargets();
		}
	}

	// ---------------------------------------------------------------- живые цены

	async function refreshLive() {
		try {
			const state = await api('/api/game/state');
			if (S.target) {
				try {
					S.target = await api(`/api/market/item?name=${encodeURIComponent(S.target.name)}`);
				}
				catch (e) {
					S.target = null;
				}
			}
			applyState(state);
			await reloadTargetsLive();
		}
		catch (e) {
			/* следующее обновление цен попробует ещё раз */
		}
	}

	window.addEventListener('fantik:prices', () => {
		if (!S.state || !S.state.run.active) {
			return;
		}
		if (S.spinning) {
			S.pendingRefresh = true; // не дёргаем интерфейс посреди вращения
			return;
		}
		refreshLive();
	});

	// ---------------------------------------------------------------- события

	function debounce(fn, ms) {
		let timer = null;
		return (...args) => {
			clearTimeout(timer);
			timer = setTimeout(() => fn(...args), ms);
		};
	}

	function bind() {
		$('inventory').addEventListener('click', event => {
			const card = event.target.closest('.skin');
			if (!card || S.spinning) {
				return;
			}
			const id = Number(card.dataset.id);
			const on = !S.selected.has(id);
			if (on) {
				S.selected.add(id);
			}
			else {
				S.selected.delete(id);
			}
			card.classList.toggle('is-selected', on);
			card.setAttribute('aria-pressed', String(on));
			stakeChanged();
		});

		$('targets').addEventListener('click', event => {
			const card = event.target.closest('.skin');
			if (!card || S.spinning) {
				return;
			}
			const target = S.targets[Number(card.dataset.index)];
			if (target) {
				selectTarget(S.target && S.target.name === target.name ? null : target);
			}
		});

		$('selectNone').addEventListener('click', () => {
			if (S.spinning) {
				return;
			}
			S.selected.clear();
			document.querySelectorAll('#inventory .skin.is-selected').forEach(card => {
				card.classList.remove('is-selected');
				card.setAttribute('aria-pressed', 'false');
			});
			stakeChanged();
		});

		$('sellBtn').addEventListener('click', sellSelected);
		$('splitBtn').addEventListener('click', () => {
			S.splitOpen = !S.splitOpen;
			renderSelectionTools();
		});
		$('splitChips').addEventListener('click', event => {
			const chip = event.target.closest('[data-parts]');
			if (chip && !chip.disabled) {
				splitSelected(Number(chip.dataset.parts));
			}
		});
		$('spinBtn').addEventListener('click', spin);
		$('buyBtn').addEventListener('click', buyTarget);
		// "По карману": самые дорогие скины, на которые хватает баланса
		$('fAffordable').addEventListener('click', () => {
			if (!(run().balance > 0)) {
				toast('На балансе пусто — продай скин или забери выигрыш в «Креше»');
				return;
			}
			clearMultiplier();
			S.filter.min = '';
			S.filter.max = run().balance.toFixed(2);
			S.filter.sort = 'desc';
			S.filter.reachable = false;
			syncFilterInputs();
			loadTargets();
		});
		$('moreBtn').addEventListener('click', () => loadTargets({ append: true }));

		$('mults').addEventListener('click', event => {
			const chip = event.target.closest('[data-mult]');
			if (chip) {
				applyMultiplier(chip.dataset.mult);
			}
		});

		$('balanceInput').addEventListener('input', event => {
			if (S.spinning) {
				return;
			}
			S.balancePart = clamp(round2(Number(event.target.value) || 0), 0, run().balance);
			stakeChanged();
		});
		document.querySelectorAll('[data-balance]').forEach(button => {
			button.addEventListener('click', () => {
				if (S.spinning) {
					return;
				}
				S.balancePart = Math.floor(run().balance * Number(button.dataset.balance) * 100) / 100;
				$('balanceInput').value = S.balancePart ? S.balancePart.toFixed(2) : '';
				stakeChanged();
			});
		});

		const filtersChanged = debounce(() => {
			S.filter.q = $('fSearch').value.trim();
			S.filter.min = $('fMin').value;
			S.filter.max = $('fMax').value;
			loadTargets();
		}, 300);
		$('fSearch').addEventListener('input', filtersChanged);
		['fMin', 'fMax'].forEach(id => $(id).addEventListener('input', () => {
			clearMultiplier();
			filtersChanged();
		}));
		$('fCategory').addEventListener('change', event => {
			S.filter.category = event.target.value;
			loadTargets();
		});
		$('fReachable').addEventListener('change', event => {
			S.filter.reachable = event.target.checked;
			loadTargets();
		});
		$('fSort').addEventListener('click', () => {
			S.filter.sort = S.filter.sort === 'asc' ? 'desc' : 'asc';
			clearMultiplier();
			syncFilterInputs();
			loadTargets();
		});
	}

	function drawTicks() {
		let lines = '';
		for (let i = 0; i < 40; i++) {
			const angle = i / 40 * 2 * Math.PI;
			const long = i % 10 === 0;
			const r1 = 140;
			const r2 = long ? 149 : 145;
			const x = Math.sin(angle);
			const y = -Math.cos(angle);
			lines += `<line x1="${(150 + x * r1).toFixed(1)}" y1="${(150 + y * r1).toFixed(1)}" x2="${(150 + x * r2).toFixed(1)}" y2="${(150 + y * r2).toFixed(1)}"></line>`;
		}
		$('wheelTicks').innerHTML = lines;
	}

	async function init() {
		drawTicks();
		bind();
		renderMultipliers();
		try {
			applyState(await api('/api/game/state'));
		}
		catch (e) {
			if (e.code === 'NO_RUN') {
				window.location.href = '/';
				return;
			}
			toast(e.message, 'bad');
			return;
		}
		syncFilterInputs();
		await loadTargets();
	}

	init();
})();
