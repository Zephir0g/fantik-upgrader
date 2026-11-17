/*
 * Страница "Креш". Точку падения ракеты знает только сервер: браузер рисует полёт по времени старта
 * раунда и несколько раз в секунду спрашивает, летит ли она ещё. Выигрыш считается по множителю
 * в момент, когда запрос "Забрать" дошёл до сервера.
 */
(() => {
	'use strict';

	const { money, escapeHtml: esc, image, api, toast, cardHtml, renderHud, showEnd } = window.Fantik;
	const $ = id => document.getElementById(id);

	const POLL_MS = 350;
	const MIN_AUTO = 1.01;
	const GRID_STEPS = [1.2, 1.5, 2, 3, 5, 10, 20, 50, 100, 200, 500, 1000];

	const S = {
		game: null,            // состояние забега с сервера
		recent: [],            // завершённые раунды
		selected: new Set(),   // id предметов в ставке
		balancePart: 0,        // сколько добавлено в ставку с баланса
		round: null,           // раунд, который сейчас на экране
		seenRoundId: null,     // чтобы не объявлять результат одного раунда дважды
		clockOffset: 0,        // часы сервера минус часы браузера, мс
		phase: 'idle',         // idle — ждём ставку, flying — ракета летит, over — показан результат
		busy: false,           // идёт запрос запуска или вывода
		polling: false,
		pollTimer: null,
		frame: null,
		lastPrices: new Map(),
	};

	const run = () => S.game.run;
	const rules = () => S.game.rules;
	const round2 = value => Math.round(value * 100) / 100;
	const clamp = (value, lo, hi) => Math.min(hi, Math.max(lo, value));
	const floor2 = value => Math.floor(value * 100 + 1e-9) / 100;
	const times = value => `${Number(value).toFixed(2)}×`;

	const stakeItems = () => S.game.inventory.filter(item => S.selected.has(item.id));
	const stakeValue = () => round2(stakeItems().reduce((sum, item) => sum + item.price, 0) + S.balancePart);

	function autoCashout() {
		const raw = $('autoInput').value.trim();
		return raw === '' ? null : Number(raw);
	}

	// ---------------------------------------------------------------- полёт

	const elapsedMs = () => Math.max(0, Date.now() + S.clockOffset - S.round.startedAtMs);

	/** Множитель летящей ракеты прямо сейчас — та же формула, что в CrashMath на сервере. */
	function liveMultiplier() {
		const raw = Math.exp(S.round.growthPerSecond * elapsedMs() / 1000);
		return Math.min(floor2(raw), S.round.maxMultiplier);
	}

	function takeOff(round) {
		S.round = round;
		S.seenRoundId = round.roundId;
		S.clockOffset = round.serverNowMs - Date.now();
		S.phase = 'flying';
		$('stage').classList.remove('is-crashed', 'is-cashed');
		$('crashNote').textContent = round.autoCashout
			? `Ставка ${money(round.stake)} · автовывод на ${times(round.autoCashout)}`
			: `Ставка ${money(round.stake)} в полёте`;
		clearInterval(S.pollTimer);
		S.pollTimer = setInterval(poll, POLL_MS);
		cancelAnimationFrame(S.frame);
		tickFrame();
	}

	function tickFrame() {
		if (S.phase !== 'flying') {
			return;
		}
		const multiplier = liveMultiplier();
		$('crashMult').textContent = times(multiplier);
		$('crashBtn').textContent = `Забрать ${money(Math.floor(S.round.stake * multiplier * 100 + 1e-6) / 100)}`;
		draw();
		S.frame = requestAnimationFrame(tickFrame);
	}

	/** Раунд закончился: показываем, чем именно. */
	function land(round) {
		clearInterval(S.pollTimer);
		cancelAnimationFrame(S.frame);
		S.round = round;
		S.seenRoundId = round.roundId;
		S.phase = 'over';
		const stage = $('stage');
		const cashed = round.status === 'CASHED';
		stage.classList.toggle('is-cashed', cashed);
		stage.classList.toggle('is-crashed', !cashed);
		if (cashed) {
			$('crashMult').textContent = times(round.cashoutMultiplier);
			$('crashNote').textContent = `Забрал ${money(round.payout)} · ракета упала бы на ${times(round.crashPoint)}`;
			toast(`Забрал ${money(round.payout)} на ${times(round.cashoutMultiplier)}. Деньги на балансе — на них можно купить скины`, 'good');
		}
		else {
			$('crashMult').textContent = times(round.crashPoint);
			$('crashNote').textContent = `Упала на ${times(round.crashPoint)} · сгорело ${money(round.stake)}`;
			toast(`Ракета упала на ${times(round.crashPoint)}. Сгорело ${money(round.stake)}`, 'bad');
		}
		draw();
	}

	/** Сверяет экран с раундом из ответа сервера. */
	function syncRound(round, { initial = false } = {}) {
		if (!round) {
			return;
		}
		if (round.status === 'FLYING') {
			if (S.phase !== 'flying' || S.round.roundId !== round.roundId) {
				takeOff(round);
			}
			return;
		}
		if (initial) {
			S.seenRoundId = round.roundId; // старый раунд: объявлять его заново незачем
			return;
		}
		if (S.phase === 'flying' || round.roundId !== S.seenRoundId) {
			land(round);
		}
	}

	async function poll() {
		if (S.polling || S.phase !== 'flying') {
			return;
		}
		S.polling = true;
		try {
			const round = await api('/api/crash/tick');
			if (S.phase === 'flying' && round && round.status !== 'FLYING') {
				land(round);
				await refresh();
			}
		}
		catch (e) {
			/* сеть моргнула — следующий опрос попробует ещё раз */
		}
		finally {
			S.polling = false;
		}
	}

	// ---------------------------------------------------------------- рисование

	function draw() {
		const canvas = $('crashCanvas');
		const dpr = window.devicePixelRatio || 1;
		const width = canvas.clientWidth;
		const height = canvas.clientHeight;
		if (canvas.width !== Math.round(width * dpr) || canvas.height !== Math.round(height * dpr)) {
			canvas.width = Math.round(width * dpr);
			canvas.height = Math.round(height * dpr);
		}
		const ctx = canvas.getContext('2d');
		ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
		ctx.clearRect(0, 0, width, height);

		const growth = S.round ? S.round.growthPerSecond : 0.07;
		// До какого множителя рисовать траекторию
		let endMultiplier = 1;
		if (S.phase === 'flying') {
			endMultiplier = Math.min(Math.exp(growth * elapsedMs() / 1000), S.round.maxMultiplier);
		}
		else if (S.phase === 'over') {
			endMultiplier = S.round.status === 'CASHED' ? S.round.cashoutMultiplier : S.round.crashPoint;
		}
		const endSeconds = Math.log(Math.max(endMultiplier, 1)) / growth;

		const pad = { left: 44, right: 26, top: 22, bottom: 26 };
		const maxSeconds = Math.max(8, endSeconds * 1.25);
		const maxMultiplier = Math.max(2, endMultiplier * 1.3);
		const x = seconds => pad.left + seconds / maxSeconds * (width - pad.left - pad.right);
		const y = multiplier => height - pad.bottom
			- (multiplier - 1) / (maxMultiplier - 1) * (height - pad.top - pad.bottom);

		// Сетка множителей
		ctx.font = '600 11px Manrope, "Segoe UI", sans-serif';
		ctx.textBaseline = 'middle';
		ctx.textAlign = 'right';
		const steps = GRID_STEPS.filter(step => step < maxMultiplier).slice(-4);
		for (const step of [1, ...steps]) {
			ctx.strokeStyle = 'rgba(151, 144, 180, 0.16)';
			ctx.lineWidth = 1;
			ctx.beginPath();
			ctx.moveTo(pad.left, y(step));
			ctx.lineTo(width - pad.right, y(step));
			ctx.stroke();
			ctx.fillStyle = '#9790b4';
			ctx.fillText(`${step}×`, pad.left - 8, y(step));
		}

		// Линия автовывода
		const auto = S.phase === 'flying' ? S.round.autoCashout : (S.phase === 'idle' ? autoCashout() : null);
		if (auto && auto > 1 && auto < maxMultiplier) {
			ctx.setLineDash([6, 6]);
			ctx.strokeStyle = 'rgba(60, 232, 169, 0.7)';
			ctx.beginPath();
			ctx.moveTo(pad.left, y(auto));
			ctx.lineTo(width - pad.right, y(auto));
			ctx.stroke();
			ctx.setLineDash([]);
			ctx.fillStyle = '#3ce8a9';
			ctx.textAlign = 'left';
			ctx.fillText(`авто ${auto}×`, pad.left + 6, y(auto) - 9);
		}

		// Траектория
		const crashed = S.phase === 'over' && S.round.status === 'CRASHED';
		const cashed = S.phase === 'over' && S.round.status === 'CASHED';
		if (endSeconds > 0) {
			const points = 80;
			ctx.beginPath();
			ctx.moveTo(x(0), y(1));
			for (let i = 1; i <= points; i++) {
				const seconds = endSeconds * i / points;
				ctx.lineTo(x(seconds), y(Math.exp(growth * seconds)));
			}
			const stroke = ctx.createLinearGradient(x(0), 0, x(endSeconds), 0);
			stroke.addColorStop(0, crashed ? '#ff5d5d' : '#ff4f93');
			stroke.addColorStop(1, crashed ? '#ff8a8a' : (cashed ? '#3ce8a9' : '#ffc857'));
			ctx.strokeStyle = stroke;
			ctx.lineWidth = 4;
			ctx.lineCap = 'round';
			ctx.lineJoin = 'round';
			ctx.stroke();
			// Заливка под траекторией
			ctx.lineTo(x(endSeconds), y(1));
			ctx.closePath();
			const fill = ctx.createLinearGradient(0, y(endMultiplier), 0, y(1));
			fill.addColorStop(0, crashed ? 'rgba(255, 93, 93, 0.22)' : 'rgba(255, 79, 147, 0.22)');
			fill.addColorStop(1, 'rgba(255, 79, 147, 0)');
			ctx.fillStyle = fill;
			ctx.fill();
		}

		// Ракета на кончике траектории, повёрнутая по касательной
		const tipX = x(endSeconds);
		const tipY = y(endMultiplier);
		const slopeX = (width - pad.left - pad.right) / maxSeconds;
		const slopeY = -growth * endMultiplier * (height - pad.top - pad.bottom) / (maxMultiplier - 1);
		ctx.save();
		ctx.translate(tipX, tipY);
		ctx.font = '30px "Segoe UI Emoji", "Apple Color Emoji", "Noto Color Emoji", sans-serif';
		ctx.textAlign = 'center';
		ctx.textBaseline = 'middle';
		if (crashed) {
			ctx.fillText('💥', 0, 0);
		}
		else {
			// Эмодзи ракеты нарисован носом вправо-вверх, под 45°
			ctx.rotate(Math.atan2(slopeY, slopeX) + Math.PI / 4);
			ctx.fillText('🚀', 0, 0);
		}
		ctx.restore();
	}

	// ---------------------------------------------------------------- отрисовка страницы

	function priceTick(key, price) {
		const previous = S.lastPrices.get(key);
		S.lastPrices.set(key, price);
		if (previous == null || previous === price) {
			return '';
		}
		return price > previous ? ' tick-up' : ' tick-down';
	}

	function renderInventory() {
		const inventory = S.game.inventory;
		const alive = new Set(inventory.map(item => item.id));
		[...S.selected].filter(id => !alive.has(id)).forEach(id => S.selected.delete(id));

		$('invCount').textContent = inventory.length;
		$('invValue').textContent = money(run().inventoryValue);
		$('selectNone').disabled = S.selected.size === 0;
		const box = $('inventory');
		if (!inventory.length) {
			box.innerHTML = `<p class="empty">Скинов нет.${run().balance > 0 ? ' Ставь с баланса — поле под ракетой.' : ''}</p>`;
			return;
		}
		box.innerHTML = inventory.map(item => cardHtml(item, {
			attrs: `data-id="${item.id}" aria-pressed="${S.selected.has(item.id)}"`,
			extraClass: (S.selected.has(item.id) ? ' is-selected' : '') + priceTick(`i${item.id}`, item.price),
		})).join('');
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
		if (S.phase === 'flying') {
			slot.classList.add('is-filled');
			slot.innerHTML = `<div class="slot__thumbs"><span class="slot__cash">🚀</span></div>
				<div class="slot__name">${esc(S.round.stakeLabel || 'Ставка')}</div>
				<div class="slot__price">${money(S.round.stake)}</div>`;
			return;
		}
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

	/** Главная кнопка: "Запустить ракету" до старта и "Забрать" во время полёта. */
	function renderControls() {
		const button = $('crashBtn');
		const hint = $('crashHint');
		const flying = S.phase === 'flying';
		button.classList.toggle('is-cashout', flying);
		hint.classList.remove('is-warn');
		$('autoInput').disabled = flying;
		$('balanceInput').disabled = flying;
		if (flying) {
			button.disabled = S.busy;
			hint.textContent = 'Жми «Забрать», пока ракета не упала';
			return;
		}
		const stake = stakeValue();
		const auto = autoCashout();
		let warn = '';
		if (!run().active) {
			warn = 'Забег окончен';
		}
		else if (!(stake > 0)) {
			warn = 'Выбери скины слева или добавь сумму с баланса';
		}
		else if (stakeItems().length > rules().maxStakeItems) {
			warn = `В одну ставку помещается не больше ${rules().maxStakeItems} предметов`;
		}
		else if (auto != null && !(auto >= MIN_AUTO)) {
			warn = `Автовывод ставится на множитель от ${MIN_AUTO}`;
		}
		button.textContent = stake > 0 ? `Запустить ракету · ${money(stake)}` : 'Запустить ракету';
		button.disabled = !!warn || S.busy;
		hint.classList.toggle('is-warn', !!warn && stake > 0);
		hint.textContent = warn || (auto
			? `Ракета сама отдаст ${money(Math.floor(stake * auto * 100) / 100)} на ${times(auto)}, если долетит`
			: 'Автовывод не задан — забирать будешь сам');
	}

	function renderRecent() {
		const box = $('crashRecent');
		if (!S.recent.length) {
			box.innerHTML = '<p class="empty">Полётов ещё не было</p>';
			return;
		}
		box.innerHTML = S.recent.map(round => {
			const cashed = round.status === 'CASHED';
			const delta = cashed ? round.payout - round.stake : -round.stake;
			return `<div class="flight${cashed ? ' is-cashed' : ''}" title="${esc(round.stakeLabel)}">
				<b>${times(round.crashPoint)}</b>
				<span>${cashed ? `забрал на ${times(round.cashoutMultiplier)}` : 'не успел'}</span>
				<i>${delta >= 0 ? '+' : '−'}${money(Math.abs(delta))}</i>
			</div>`;
		}).join('');
	}

	function applyState(view, { initial = false, endDelay = 0 } = {}) {
		S.game = view.game;
		S.recent = view.recent;
		syncRound(view.game.crash, { initial });
		renderHud(run());
		renderInventory();
		renderBalanceRow();
		renderStakeSlot();
		renderRecent();
		renderControls();
		if (S.phase !== 'flying') {
			draw();
		}
		if (!run().active) {
			setTimeout(() => showEnd(run()), endDelay);
		}
	}

	async function refresh() {
		try {
			applyState(await api('/api/crash/state'), { endDelay: 1300 });
		}
		catch (e) {
			/* следующее обновление попробует ещё раз */
		}
	}

	// ---------------------------------------------------------------- действия игрока

	function stakeChanged() {
		if (S.phase === 'over') {
			// Игрок собирает новую ставку — убираем результат прошлого полёта
			S.phase = 'idle';
			$('stage').classList.remove('is-crashed', 'is-cashed');
			$('crashMult').textContent = times(1);
			$('crashNote').textContent = 'Собери ставку и запускай';
		}
		$('selectNone').disabled = S.selected.size === 0;
		renderStakeSlot();
		renderControls();
		draw();
	}

	async function launch() {
		S.busy = true;
		renderControls();
		try {
			const view = await api('/api/crash/start', {
				method: 'POST',
				body: JSON.stringify({
					itemIds: [...S.selected],
					balanceAmount: S.balancePart,
					autoCashout: autoCashout(),
				}),
			});
			S.selected.clear();
			S.balancePart = 0;
			S.busy = false;
			applyState(view, { endDelay: 1300 });
		}
		catch (e) {
			S.busy = false;
			toast(e.message, 'bad');
			await refresh();
			renderControls();
		}
	}

	async function cashOut() {
		S.busy = true;
		renderControls();
		try {
			const view = await api('/api/crash/cashout', { method: 'POST' });
			S.busy = false;
			applyState(view, { endDelay: 1300 });
		}
		catch (e) {
			S.busy = false;
			toast(e.message, 'bad');
			await refresh();
		}
	}

	function bind() {
		$('inventory').addEventListener('click', event => {
			const card = event.target.closest('.skin');
			if (!card || S.phase === 'flying' || S.busy) {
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

		$('selectNone').addEventListener('click', () => {
			if (S.phase === 'flying') {
				return;
			}
			S.selected.clear();
			document.querySelectorAll('#inventory .skin.is-selected').forEach(card => {
				card.classList.remove('is-selected');
				card.setAttribute('aria-pressed', 'false');
			});
			stakeChanged();
		});

		$('crashBtn').addEventListener('click', () => {
			if (S.busy) {
				return;
			}
			if (S.phase === 'flying') {
				cashOut();
			}
			else {
				launch();
			}
		});

		$('balanceInput').addEventListener('input', event => {
			S.balancePart = clamp(round2(Number(event.target.value) || 0), 0, run().balance);
			stakeChanged();
		});
		document.querySelectorAll('[data-balance]').forEach(button => {
			button.addEventListener('click', () => {
				if (S.phase === 'flying') {
					return;
				}
				S.balancePart = Math.floor(run().balance * Number(button.dataset.balance) * 100) / 100;
				$('balanceInput').value = S.balancePart ? S.balancePart.toFixed(2) : '';
				stakeChanged();
			});
		});

		$('autoInput').addEventListener('input', stakeChanged);
		document.querySelectorAll('[data-auto]').forEach(button => {
			button.addEventListener('click', () => {
				if (S.phase === 'flying') {
					return;
				}
				$('autoInput').value = button.dataset.auto;
				stakeChanged();
			});
		});

		window.addEventListener('resize', () => {
			if (S.phase !== 'flying') {
				draw();
			}
		});
		// Цены обновились: пока ракета не в воздухе, перечитываем инвентарь
		window.addEventListener('fantik:prices', () => {
			if (S.game && run().active && S.phase !== 'flying' && !S.busy) {
				refresh();
			}
		});
	}

	async function init() {
		bind();
		try {
			applyState(await api('/api/crash/state'), { initial: true });
		}
		catch (e) {
			if (e.code === 'NO_RUN') {
				window.location.href = '/';
				return;
			}
			toast(e.message, 'bad');
		}
	}

	init();
})();
