/*
 * Общее для всех страниц: индикатор ленты цен в шапке, бегущая строка и SSE-подписка.
 * Когда сервер сообщает об обновлении цен, на window летит событие "fantik:prices" —
 * страница апгрейдера по нему перечитывает инвентарь и витрину.
 */
window.Fantik = (() => {
	'use strict';

	/** Игра страницы (cs2 / dota2) — её рынок, витрину и ленту цен запрашивает JS. Ставит шаблон. */
	const game = document.documentElement.dataset.game || 'cs2';

	const usd = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });
	const money = value => usd.format(Number(value) || 0);

	const ESCAPES = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
	const escapeHtml = value => String(value ?? '').replace(/[&<>"']/g, ch => ESCAPES[ch]);

	/** Картинки Steam умеют отдавать уменьшенную версию, если дописать размер к адресу. */
	function image(url, size) {
		if (!url) {
			return '';
		}
		return /steamstatic\.com\/economy\/image\//.test(url) && !/\/\d+fx\d+f$/.test(url) ? `${url}/${size}` : url;
	}

	// ---------- индикатор ленты ----------

	const feedBox = document.getElementById('feed');
	const feedText = document.getElementById('feedText');
	let feed = null;

	function agoText(ms) {
		const seconds = Math.max(0, Math.round((Date.now() - ms) / 1000));
		if (seconds < 5) {
			return 'только что';
		}
		if (seconds < 90) {
			return `${seconds} с назад`;
		}
		if (seconds < 5400) {
			return `${Math.round(seconds / 60)} мин назад`;
		}
		return `${Math.round(seconds / 3600)} ч назад`;
	}

	function renderFeed() {
		if (!feedBox || !feed) {
			return;
		}
		feedBox.classList.remove('is-live', 'is-stale', 'is-down');
		if (!feed.ready) {
			feedBox.classList.add('is-down');
			feedText.textContent = feed.lastError ? 'Рынок недоступен — цены не загружены' : 'Загружаю цены с рынка…';
			feedBox.title = feed.lastError || '';
			return;
		}
		// Данные считаются свежими, пока не пропущено больше трёх обновлений подряд
		const stale = feed.fromCache || Date.now() - feed.updatedAtMs > feed.refreshIntervalMs * 3 + 30000;
		feedBox.classList.add(stale ? 'is-stale' : 'is-live');
		const count = feed.priced.toLocaleString('ru-RU');
		feedText.textContent = `${feed.sourceTitle}${feed.fromCache ? ' (кэш)' : ''} · ${count} цен · ${agoText(feed.updatedAtMs)}`;
		feedBox.title = feed.lastError
			? `Последняя попытка обновления не удалась: ${feed.lastError}`
			: 'Источник цен и время последнего обновления';
	}

	// ---------- бегущая строка ----------

	const track = document.getElementById('tickerTrack');

	function renderTicker(entries) {
		if (!track || !entries || !entries.length) {
			return;
		}
		const html = entries.map(entry => {
			let change = '';
			if (entry.changePct != null && Math.abs(entry.changePct) >= 0.01) {
				const up = entry.changePct > 0;
				change = `<i class="${up ? 'up' : 'down'}">${up ? '▲' : '▼'} ${Math.abs(entry.changePct).toFixed(2)}%</i>`;
			}
			return `<span class="ticker__item"><span>${escapeHtml(entry.label)}</span><b>${money(entry.price)}</b>${change}</span>`;
		}).join('');
		// Две копии подряд — чтобы анимация сдвига на -50% зацикливалась без шва
		track.innerHTML = html + html;
		track.style.setProperty('--ticker-duration', `${Math.max(40, entries.length * 4)}s`);
	}

	// ---------- SSE ----------

	function connect() {
		const source = new EventSource(`/api/prices/stream?game=${game}`);
		source.addEventListener('hello', event => {
			feed = JSON.parse(event.data).feed;
			renderFeed();
		});
		source.addEventListener('prices', event => {
			const tick = JSON.parse(event.data);
			feed = tick.feed;
			renderFeed();
			renderTicker(tick.movers);
			window.dispatchEvent(new CustomEvent('fantik:prices', { detail: tick }));
		});
		// При обрыве EventSource переподключается сам
	}

	async function loadTicker() {
		try {
			const response = await fetch(`/api/market/ticker?game=${game}`);
			const data = await response.json();
			feed = feed || data.feed;
			renderFeed();
			renderTicker(data.entries);
		}
		catch (e) {
			/* лента — украшение, без неё страница работает */
		}
	}

	// ---------- мелочи ----------

	document.querySelectorAll('form[data-confirm]').forEach(form => {
		form.addEventListener('submit', event => {
			if (!window.confirm(form.dataset.confirm)) {
				event.preventDefault();
			}
		});
	});

	// Цели "Рогалика" зависят от сложности: доступны только суммы больше стартового бюджета,
	// по умолчанию предлагается бюджет x10
	const goalSelect = document.getElementById('roguelikeGoal');
	if (goalSelect) {
		const whole = new Intl.NumberFormat('ru-RU');
		const difficulties = document.querySelectorAll('#roguelikeForm input[name="difficulty"]');
		const syncGoals = () => {
			const picked = [...difficulties].find(radio => radio.checked);
			const budget = picked ? Number(picked.dataset.budget) : 0;
			let firstReachable = null;
			let preferred = null;
			for (const option of goalSelect.options) {
				const goal = Number(option.value);
				const reachable = goal > budget;
				option.disabled = !reachable;
				option.hidden = !reachable;
				option.textContent = `$${whole.format(goal)}`
					+ (reachable && budget > 0 ? ` · ×${Number((goal / budget).toFixed(1))}` : '');
				firstReachable = firstReachable || (reachable ? option : null);
				preferred = goal === budget * 10 ? option : preferred;
			}
			const choice = preferred || firstReachable;
			if (choice) {
				choice.selected = true;
			}
		};
		difficulties.forEach(radio => radio.addEventListener('change', syncGoals));
		syncGoals();
	}

	const dateFormat = new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', timeStyle: 'short' });
	document.querySelectorAll('time[data-ts]').forEach(node => {
		node.textContent = dateFormat.format(new Date(Number(node.dataset.ts)));
	});

	if (feedBox) {
		loadTicker();
		connect();
		setInterval(renderFeed, 1000);
	}

	// ---------- общее для страниц апгрейдера и "Креша" ----------

	/** Запрос к JSON API. Ошибка сервера превращается в исключение с его сообщением и кодом. */
	async function api(path, options) {
		const response = await fetch(path, { headers: { 'Content-Type': 'application/json' }, ...options });
		let data = null;
		try {
			data = await response.json();
		}
		catch (e) {
			/* пустое тело */
		}
		if (!response.ok) {
			const error = new Error((data && data.message) || 'Сервер не ответил. Попробуй ещё раз');
			error.code = data && data.code;
			throw error;
		}
		return data;
	}

	function toast(message, kind) {
		const box = document.getElementById('toasts');
		if (!box) {
			return;
		}
		const node = document.createElement('div');
		node.className = `toast${kind ? ` is-${kind}` : ''}`;
		node.textContent = message;
		box.append(node);
		setTimeout(() => node.remove(), 4500);
	}

	/**
	 * Карточка скина: и для инвентаря, и для витрины. По умолчанию сама карточка — кнопка; с
	 * {@code footer} (например, кнопкой "Купить") она становится блоком, чтобы не вкладывать кнопку в кнопку.
	 */
	function cardHtml(view, { attrs = '', extraClass = '', chance = false, footer = '' } = {}) {
		const rarity = /^#[0-9a-f]{3,8}$/i.test(view.rarityColor || '') ? view.rarityColor : '#6b6489';
		const flags = (view.stattrak ? '<span class="skin__flag skin__flag--st">ST</span>' : '')
			+ (view.souvenir ? '<span class="skin__flag skin__flag--sv">SV</span>' : '');
		const tag = footer ? 'div' : 'button';
		return `<${tag} ${footer ? '' : 'type="button" '}class="skin${extraClass}" style="--rarity:${rarity}" title="${escapeHtml(view.name)}" ${attrs}>
			<span class="skin__top"><span>${escapeHtml(view.wear || '')}</span>${flags}${chance ? '<span class="skin__chance" hidden></span>' : ''}</span>
			<img class="skin__img" loading="lazy" decoding="async" src="${escapeHtml(image(view.image, '200fx150f'))}" alt="">
			<span class="skin__title">${escapeHtml(view.title)}</span>
			<span class="skin__sub">${escapeHtml(view.subtitle || ' ')}</span>
			<span class="skin__price">${money(view.price)}</span>
			${footer}
		</${tag}>`;
	}

	// ---------- прогресс: уровень и достижения ----------

	const shownUnlocks = new Set();

	/** Уровень в шапке и всплывающие уведомления о новых достижениях — после каждого ответа сервера. */
	function renderProgress(state) {
		const profile = state && state.profile;
		if (profile) {
			setText('levelBadge', String(profile.level));
			setText('levelXp', `${profile.levelXp} / ${profile.levelSize} XP`);
			const fill = document.getElementById('levelFill');
			if (fill) {
				fill.style.width = `${Math.min(100, profile.levelXp / Math.max(1, profile.levelSize) * 100)}%`;
			}
		}
		for (const unlock of (state && state.unlocked) || []) {
			if (shownUnlocks.has(unlock.code)) {
				continue;
			}
			shownUnlocks.add(unlock.code);
			achievementToast(unlock);
		}
	}

	function achievementToast(unlock) {
		const box = document.getElementById('toasts');
		if (!box) {
			return;
		}
		const node = document.createElement('a');
		node.className = 'toast toast--achievement';
		node.href = '/achievements';
		const reward = unlock.rewardName
			? `<span class="toast__reward"><img src="${escapeHtml(image(unlock.rewardImage, '128fx96f'))}" alt="">
				Награда: ${escapeHtml(unlock.rewardName)} · <b>${money(unlock.rewardPrice)}</b></span>`
			: '';
		node.innerHTML = `<span class="toast__icon">${escapeHtml(unlock.icon)}</span>
			<span class="toast__body"><small>Достижение открыто</small><b>${escapeHtml(unlock.title)}</b>
			<span>${escapeHtml(unlock.description)}</span>${reward}</span>`;
		box.append(node);
		setTimeout(() => node.remove(), 7000);
	}

	const setText = (id, text) => {
		const node = document.getElementById(id);
		if (node) {
			node.textContent = text;
		}
	};

	/** Шапка с капиталом и прогрессом к цели (фрагмент hud в layout.html). */
	function renderHud(run) {
		setText('hudMode', run.mode === 'STEAM'
			? (run.steamName ? `Инвентарь ${run.steamName}` : run.modeTitle)
			: [run.modeTitle, run.difficultyTitle].filter(Boolean).join(' · '));
		setText('hudEdge', String(Number((run.houseEdge * 100).toFixed(2))));
		setText('hudWorth', money(run.netWorth));
		setText('hudGoal', money(run.goal).replace(/\.00$/, ''));

		// Логарифмическая шкала: от десятой доли стартового капитала до цели
		const floor = Math.max(run.startWorth / 10, 0.01);
		const position = value => Math.min(1, Math.max(0,
			Math.log(Math.max(value, floor) / floor) / Math.log(run.goal / floor)));
		document.getElementById('hudProgress').style.width = `${position(run.netWorth) * 100}%`;
		document.getElementById('hudStartMark').style.left = `${position(run.startWorth) * 100}%`;
		setText('hudStart', `старт ${money(run.startWorth)}`);
		const share = run.netWorth / run.goal * 100;
		setText('hudPct', `${share.toFixed(share < 10 ? 2 : 1)}% цели`);

		setText('hudBalance', money(run.balance));
		// Ставка, которая сейчас летит в "Креше", уже не в инвентаре, но ещё не проиграна
		setText('hudInventory', money(run.inventoryValue) + (run.inPlay > 0 ? ` + ${money(run.inPlay)} в полёте` : ''));
		setText('hudPeak', money(run.peakWorth));
		setText('hudUpgrades', `${run.wins} из ${run.upgrades}`);
	}

	/** Окно с итогами, когда забег закончился. */
	function showEnd(run) {
		const copy = {
			WON: ['Цель взята', 'Фантики твои', `Капитал дошёл до ${money(run.netWorth)}. Обналичить нельзя, гордиться можно.`],
			BUSTED: ['Забег окончен', 'Всё проиграно', 'Последняя ставка сгорела, в инвентаре пусто. Хорошо, что это были фантики.'],
			ABANDONED: ['Забег окончен', 'Забег брошен', 'Этот забег уже в истории.'],
		}[run.status] || ['Забег окончен', run.statusTitle, ''];
		const modal = document.getElementById('endModal');
		modal.classList.toggle('is-won', run.status === 'WON');
		modal.classList.toggle('is-busted', run.status === 'BUSTED');
		setText('endKicker', copy[0]);
		setText('endTitle', copy[1]);
		setText('endText', copy[2]);
		document.getElementById('endStats').innerHTML = `
			<div><dt>Старт</dt><dd>${money(run.startWorth)}</dd></div>
			<div><dt>Рекорд</dt><dd>${money(run.peakWorth)}</dd></div>
			<div><dt>Апгрейды</dt><dd>${run.wins} из ${run.upgrades}</dd></div>`;
		modal.hidden = false;
	}

	return { game, money, escapeHtml, image, api, toast, cardHtml, renderHud, showEnd, renderProgress };
})();
