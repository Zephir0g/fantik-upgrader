/*
 * Магазин: покупка скинов с баланса и продажа своих на баланс — по рыночной цене, без комиссии.
 * Капитал при этом не меняется, меняется только то, чем игрок владеет.
 */
(() => {
	'use strict';

	const { money, api, toast, cardHtml, renderHud, showEnd, renderProgress } = window.Fantik;
	const $ = id => document.getElementById(id);

	const PAGE_SIZE = 36;
	const round2 = value => Math.round(value * 100) / 100;

	const S = {
		state: null,
		selected: new Set(),
		items: [],
		total: 0,
		page: 0,
		pages: 0,
		seq: 0,
		busy: false,
		fresh: new Set(),
		filter: { q: '', min: '', max: '', category: '', sort: 'desc', affordable: true },
	};

	const run = () => S.state.run;

	// ---------------------------------------------------------------- отрисовка

	function renderInventory() {
		const inventory = S.state.inventory;
		const alive = new Set(inventory.map(item => item.id));
		[...S.selected].filter(id => !alive.has(id)).forEach(id => S.selected.delete(id));
		$('invCount').textContent = inventory.length;
		$('invValue').textContent = money(run().inventoryValue);
		const box = $('inventory');
		box.innerHTML = inventory.length
			? inventory.map(item => cardHtml(item, {
				attrs: `data-id="${item.id}" aria-pressed="${S.selected.has(item.id)}"`,
				extraClass: (S.selected.has(item.id) ? ' is-selected' : '') + (S.fresh.has(item.id) ? ' is-new' : ''),
			})).join('')
			: '<p class="empty">Инвентарь пуст. Купи что-нибудь на витрине справа.</p>';
		S.fresh = new Set();
		renderTools();
	}

	function renderTools() {
		const chosen = S.state.inventory.filter(item => S.selected.has(item.id));
		const sum = round2(chosen.reduce((acc, item) => acc + item.price, 0));
		$('sellBtn').disabled = !chosen.length || S.busy;
		$('sellBtn').textContent = chosen.length ? `Продать ${chosen.length} за ${money(sum)}` : 'Продать выбранное';
		$('selectNone').disabled = !chosen.length;
		$('selectAll').disabled = !S.state.inventory.length;
	}

	function renderMarket() {
		$('shopBalance').textContent = money(run().balance);
		$('marketTotal').textContent = S.total ? `${S.total.toLocaleString('ru-RU')} шт.` : '';
		const box = $('market');
		if (!S.items.length) {
			box.innerHTML = `<p class="empty">${S.filter.affordable && !(run().balance > 0)
				? 'На балансе пусто. Продай скин слева или забери выигрыш — и возвращайся.'
				: 'Под такие условия скинов нет. Ослабь фильтры.'}</p>`;
		}
		else {
			box.innerHTML = S.items.map((item, index) => {
				const missing = round2(item.price - run().balance);
				const button = missing > 0
					? `<button class="buy" type="button" disabled title="Не хватает ${money(missing)}">Не хватает ${money(missing)}</button>`
					: `<button class="buy" type="button" data-buy="${index}">Купить</button>`;
				return cardHtml(item, { footer: button, extraClass: missing > 0 ? ' is-dim' : '' });
			}).join('');
		}
		$('moreBtn').hidden = S.page + 1 >= S.pages;
	}

	function applyState(state) {
		S.state = state;
		renderHud(state.run);
		renderProgress(state);
		renderInventory();
		renderMarket();
		if (!state.run.active) {
			showEnd(state.run);
		}
	}

	// ---------------------------------------------------------------- витрина

	function params(page) {
		const f = S.filter;
		const p = new URLSearchParams({ game: Fantik.game, sort: f.sort, page, size: PAGE_SIZE });
		if (f.q) {
			p.set('q', f.q);
		}
		if (f.category) {
			p.set('category', f.category);
		}
		if (f.min !== '') {
			p.set('min', Number(f.min).toFixed(2));
		}
		let max = f.max !== '' ? Number(f.max) : null;
		if (f.affordable) {
			max = max == null ? run().balance : Math.min(max, run().balance);
		}
		if (max != null) {
			p.set('max', Math.max(0, max).toFixed(2));
		}
		return p;
	}

	async function loadMarket({ append = false } = {}) {
		const seq = ++S.seq;
		try {
			const data = await api(`/api/market/targets?${params(append ? S.page + 1 : 0)}`);
			if (seq !== S.seq) {
				return;
			}
			S.items = append ? S.items.concat(data.items) : data.items;
			S.total = data.total;
			S.page = data.page;
			S.pages = data.pages;
			renderMarket();
		}
		catch (e) {
			toast(e.message, 'bad');
		}
	}

	// ---------------------------------------------------------------- действия

	async function buy(item) {
		if (S.busy) {
			return;
		}
		S.busy = true;
		try {
			const result = await api('/api/game/buy', {
				method: 'POST',
				body: JSON.stringify({ target: item.name, expectedPrice: item.price }),
			});
			S.fresh = new Set([result.itemId]);
			applyState(result.state);
			toast(`Куплено: ${item.title} | ${item.subtitle} за ${money(result.price)}`, 'good');
			await loadMarket();
		}
		catch (e) {
			toast(e.message, 'bad');
			await refresh();
		}
		finally {
			S.busy = false;
			renderTools();
		}
	}

	async function sellSelected() {
		const chosen = S.state.inventory.filter(item => S.selected.has(item.id));
		if (!chosen.length || S.busy) {
			return;
		}
		const sum = round2(chosen.reduce((acc, item) => acc + item.price, 0));
		if (!window.confirm(`Продать предметов: ${chosen.length} за ${money(sum)}? Сумма упадёт на баланс.`)) {
			return;
		}
		S.busy = true;
		try {
			const state = await api('/api/game/sell', {
				method: 'POST',
				body: JSON.stringify({ itemIds: chosen.map(item => item.id) }),
			});
			S.selected.clear();
			applyState(state);
			toast(`На баланс зачислено ${money(sum)}`, 'good');
			await loadMarket();
		}
		catch (e) {
			toast(e.message, 'bad');
			await refresh();
		}
		finally {
			S.busy = false;
			renderTools();
		}
	}

	async function refresh() {
		try {
			applyState(await api('/api/game/state'));
		}
		catch (e) {
			/* следующее обновление попробует ещё раз */
		}
	}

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
			if (!card || S.busy) {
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
			renderTools();
		});
		$('market').addEventListener('click', event => {
			const button = event.target.closest('[data-buy]');
			if (button) {
				buy(S.items[Number(button.dataset.buy)]);
			}
		});
		$('selectAll').addEventListener('click', () => {
			S.state.inventory.forEach(item => S.selected.add(item.id));
			renderInventory();
		});
		$('selectNone').addEventListener('click', () => {
			S.selected.clear();
			renderInventory();
		});
		$('sellBtn').addEventListener('click', sellSelected);
		$('moreBtn').addEventListener('click', () => loadMarket({ append: true }));

		const filtersChanged = debounce(() => {
			S.filter.q = $('fSearch').value.trim();
			S.filter.min = $('fMin').value;
			S.filter.max = $('fMax').value;
			loadMarket();
		}, 300);
		['fSearch', 'fMin', 'fMax'].forEach(id => $(id).addEventListener('input', filtersChanged));
		$('fCategory').addEventListener('change', event => {
			S.filter.category = event.target.value;
			loadMarket();
		});
		$('fAffordable').addEventListener('change', event => {
			S.filter.affordable = event.target.checked;
			loadMarket();
		});
		$('fSort').addEventListener('click', () => {
			S.filter.sort = S.filter.sort === 'asc' ? 'desc' : 'asc';
			$('fSort').textContent = S.filter.sort === 'asc' ? 'Сначала дешёвые' : 'Сначала дорогие';
			loadMarket();
		});

		// Цены обновились — перечитываем и инвентарь, и витрину
		window.addEventListener('fantik:prices', async () => {
			if (S.state && run().active && !S.busy) {
				await refresh();
				await loadMarket();
			}
		});
	}

	async function init() {
		bind();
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
		await loadMarket();
	}

	init();
})();
