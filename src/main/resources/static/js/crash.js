/*
 * Страница "Креш".
 *
 * Точку падения знает только сервер: браузер рисует полёт по времени старта раунда и несколько раз
 * в секунду спрашивает, летит ли ракета. Выигрыш считается по множителю в момент, когда запрос
 * "Забрать" дошёл до сервера, и сразу превращается в скин.
 *
 * После вывода ракета летит дальше до настоящей точки падения — видно, сколько можно было забрать.
 * После каждого раунда браузер сам пересчитывает SHA-256 и HMAC раскрытого сида и сверяет
 * множитель: так видно, что сервер его не подкручивал.
 */
(() => {
	'use strict';

	const { money, escapeHtml: esc, image, api, toast, cardHtml, renderHud, showEnd, renderProgress } = window.Fantik;
	const $ = id => document.getElementById(id);

	const POLL_MS = 300;
	const MIN_AUTO = 1.01;
	const SKIP_SPEED = 8;
	const SKIP_AFTER_MS = 3000;
	const GRID_STEPS = [1.2, 1.5, 2, 3, 5, 10, 20, 50, 100, 200, 500, 1000];
	const SEED_KEY = 'fantik.clientSeed';
	const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

	const S = {
		game: null,
		recent: [],
		nextSeedHash: null,
		selected: new Set(),
		balancePart: 0,
		round: null,           // раунд, который сейчас на экране
		phase: 'idle',         // idle — ракеты не было, flying — летит со ставкой, watching — игрок вышел, ракета летит дальше, over — упала
		clockOffset: 0,        // часы сервера минус часы браузера, мс
		sim: 0,                // сколько миллисекунд полёта показывает анимация
		warp: 0,               // насколько анимация убежала вперёд из-за "Досмотреть быстрее"
		speed: 1,
		cashed: null,          // { m, t } — где игрок забрал выигрыш
		busy: false,
		polling: false,
		pollTimer: null,
		lastPrices: new Map(),
		verified: new Map(),   // roundId -> результат проверки в браузере
		clientSeed: null,
	};

	const FX = {
		stars: [],
		particles: [],
		rings: [],
		shakeUntil: 0,
		last: 0,
		view: { t: 8, m: 2 },
		angle: -0.6,
		tip: null,
		exploded: false,
	};

	const run = () => S.game.run;
	const rules = () => S.game.rules;
	const round2 = value => Math.round(value * 100) / 100;
	const clamp = (value, lo, hi) => Math.min(hi, Math.max(lo, value));
	const floor2 = value => Math.floor(value * 100 + 1e-9) / 100;
	const times = value => `×${Number(value).toFixed(2)}`;
	const growth = () => (S.round ? S.round.growthPerSecond : 0.07);
	const maxMult = () => (S.round ? Number(S.round.maxMultiplier) : 1000);
	const timeTo = multiplier => Math.log(Math.max(1, Number(multiplier))) / growth() * 1000;
	const realElapsed = () => Math.max(0, Date.now() + S.clockOffset - S.round.startedAtMs);
	const short = hash => (hash ? `${hash.slice(0, 10)}…${hash.slice(-6)}` : '—');

	const stakeItems = () => S.game.inventory.filter(item => S.selected.has(item.id));
	const stakeValue = () => round2(stakeItems().reduce((sum, item) => sum + item.price, 0) + S.balancePart);

	function autoCashout() {
		const raw = $('autoInput').value.trim();
		return raw === '' ? null : Number(raw);
	}

	// ---------------------------------------------------------------- сид игрока

	function loadClientSeed() {
		let seed = null;
		try {
			seed = window.localStorage.getItem(SEED_KEY);
		}
		catch (e) {
			/* приватный режим — сид будет жить до перезагрузки */
		}
		if (!/^[A-Za-z0-9_-]{1,64}$/.test(seed || '')) {
			seed = newClientSeed();
		}
		S.clientSeed = seed;
		$('clientSeedText').textContent = seed;
	}

	function newClientSeed() {
		const bytes = new Uint8Array(9);
		window.crypto.getRandomValues(bytes);
		const seed = Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('');
		try {
			window.localStorage.setItem(SEED_KEY, seed);
		}
		catch (e) {
			/* не страшно */
		}
		S.clientSeed = seed;
		$('clientSeedText').textContent = seed;
		return seed;
	}

	// ---------------------------------------------------------------- проверка честности

	const hex = buffer => Array.from(new Uint8Array(buffer), b => b.toString(16).padStart(2, '0')).join('');

	/** Пересчитывает раунд в браузере: SHA-256 сида против хэша и HMAC против множителя. */
	async function verify(round) {
		const f = round && round.fairness;
		if (!f || !f.serverSeed || round.crashPoint == null) {
			return null;
		}
		if (S.verified.has(round.roundId)) {
			return S.verified.get(round.roundId);
		}
		if (!(window.crypto && window.crypto.subtle)) {
			const result = { ok: null };
			S.verified.set(round.roundId, result);
			return result;
		}
		const enc = new TextEncoder();
		const hash = hex(await crypto.subtle.digest('SHA-256', enc.encode(f.serverSeed)));
		const key = await crypto.subtle.importKey('raw', enc.encode(f.serverSeed), { name: 'HMAC', hash: 'SHA-256' },
			false, ['sign']);
		const message = `${f.clientSeed}:${f.nonce}`;
		const hmac = hex(await crypto.subtle.sign('HMAC', key, enc.encode(message)));
		// Те же целые числа, что на сервере (ProvablyFair.java), — результат совпадает до цента
		const h = BigInt(`0x${hmac.slice(0, 13)}`);
		const two52 = 1n << 52n;
		const basis = BigInt(Math.round((1 - Number(f.houseEdge)) * 10000));
		let cents = basis * two52 / ((two52 - h) * 100n);
		const maxCents = BigInt(Math.round(Number(round.maxMultiplier) * 100));
		cents = cents < 100n ? 100n : (cents > maxCents ? maxCents : cents);
		const point = Number(cents) / 100;
		const hashOk = hash === f.serverSeedHash;
		const result = {
			ok: hashOk && Math.abs(point - Number(round.crashPoint)) < 0.001,
			hashOk, point, hash, hmac, message, h: h.toString(),
		};
		S.verified.set(round.roundId, result);
		return result;
	}

	async function verifyRecent() {
		const pending = S.recent.filter(round => !S.verified.has(round.roundId));
		for (const round of pending) {
			await verify(round);
		}
		if (pending.length) {
			renderRecent();
			renderFair();
		}
	}

	// ---------------------------------------------------------------- раунды

	function takeOff(round) {
		S.round = round;
		S.phase = 'flying';
		S.clockOffset = round.serverNowMs - Date.now();
		S.sim = realElapsed();
		S.warp = 0;
		S.speed = 1;
		S.cashed = null;
		FX.exploded = false;
		FX.particles = [];
		FX.rings = [];
		$('crashPrize').hidden = true;
		setStage('');
		clearInterval(S.pollTimer);
		S.pollTimer = setInterval(poll, POLL_MS);
		renderFair();
	}

	/** Раунд закончился на сервере: игрок вышел (ракета летит дальше) или ракета упала. */
	function land(round) {
		clearInterval(S.pollTimer);
		S.round = round;
		const crashT = timeTo(round.crashPoint);
		if (round.status === 'CASHED') {
			S.cashed = { m: Number(round.cashoutMultiplier), t: timeTo(round.cashoutMultiplier) };
			showPrize(round);
			toast(round.prize
				? `Забрал на ${times(round.cashoutMultiplier)}: ${round.prize.title} | ${round.prize.subtitle} за ${money(round.prize.price)}`
				: `Забрал ${money(round.payout)} на ${times(round.cashoutMultiplier)}`, 'good');
			setStage('is-cashed');
			const real = realElapsed();
			if (crashT - S.cashed.t > 30 && real < crashT) {
				S.phase = 'watching';
				S.warp = Math.max(0, S.cashed.t - real);
				S.speed = 1;
			}
			else {
				S.sim = crashT;
				explode(true);
			}
		}
		else {
			S.cashed = null;
			S.sim = crashT;
			explode(false);
			toast(`Ракета упала на ${times(round.crashPoint)}. Сгорело ${money(round.stake)}`, 'bad');
		}
		verify(round).then(() => {
			renderFair();
			renderRecent();
		});
		renderControls();
		renderStakeSlot();
	}

	/** При загрузке страницы последний раунд уже закончен: рисуем его итог без анимации и уведомлений. */
	function showFinished(round) {
		S.round = round;
		S.phase = 'over';
		S.clockOffset = round.serverNowMs - Date.now();
		S.sim = timeTo(round.crashPoint);
		S.cashed = round.status === 'CASHED' ? { m: Number(round.cashoutMultiplier), t: timeTo(round.cashoutMultiplier) } : null;
		FX.exploded = true;
		const t = S.sim / 1000;
		const m = Number(round.crashPoint);
		FX.view = { t: Math.max(8, t * 1.25 + 1), m: Math.max(2, 1 + (m - 1) * 1.3) };
		setStage(round.status === 'CASHED' ? 'is-cashed is-exploded' : 'is-crashed is-exploded');
		if (round.status === 'CASHED') {
			showPrize(round);
		}
		verify(round).then(() => {
			renderFair();
			renderRecent();
		});
	}

	function finishWatching() {
		explode(true);
	}

	function explode(cashedOut) {
		S.phase = 'over';
		S.speed = 1;
		$('crashSkip').hidden = true;
		setStage(cashedOut ? 'is-cashed is-exploded' : 'is-crashed is-exploded');
		FX.exploded = true;
		if (FX.tip && !reducedMotion) {
			const colors = ['#ff5d5d', '#ff8a3d', '#ffc857', '#fff3c4', '#ff4f93'];
			for (let i = 0; i < 90; i++) {
				const angle = Math.random() * Math.PI * 2;
				const speed = 60 + Math.random() * 280;
				FX.particles.push({
					x: FX.tip.x, y: FX.tip.y,
					vx: Math.cos(angle) * speed, vy: Math.sin(angle) * speed,
					life: 0, max: 0.5 + Math.random() * 0.9, size: 1.5 + Math.random() * 3.5,
					color: colors[i % colors.length], drag: 0.94, gravity: 140,
				});
			}
			FX.rings.push({ x: FX.tip.x, y: FX.tip.y, life: 0, max: 0.6 });
			FX.shakeUntil = performance.now() + 450;
		}
		renderReadout();
		renderControls();
	}

	function setStage(classes) {
		$('stage').className = `stage ${classes}`.trim();
	}

	function showPrize(round) {
		const box = $('crashPrize');
		const prize = round.prize;
		if (!prize) {
			// так бывает, если выигрыш дешевле любого скина (или раунд сыгран до появления призов)
			box.innerHTML = `<div class="prize__body"><small>Выигрыш ${times(round.cashoutMultiplier)}</small>
				<b>${money(round.payout)}</b><span>зачислено на баланс</span></div>`;
		}
		else {
			const change = Number(prize.change) > 0.004 ? `<em>+${money(prize.change)} сдачи на баланс</em>` : '';
			box.innerHTML = `<img src="${esc(image(prize.image, '200fx150f'))}" alt="">
				<div class="prize__body"><small>Твой выигрыш · ${times(round.cashoutMultiplier)}</small>
				<b>${esc(prize.title)} | ${esc(prize.subtitle)}</b>
				<span>${esc(prize.wear || '')} ${money(prize.price)}</span>${change}</div>`;
			box.style.setProperty('--rarity', /^#[0-9a-f]{3,8}$/i.test(prize.rarityColor || '') ? prize.rarityColor : '#6b6489');
		}
		box.hidden = false;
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
		if (S.round && S.round.roundId === round.roundId && S.phase !== 'flying') {
			S.round = round; // уже показываем этот раунд — просто свежие данные
			return;
		}
		if (initial || S.phase === 'idle' || S.phase === 'over') {
			showFinished(round);
			return;
		}
		land(round);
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

	// ---------------------------------------------------------------- анимация

	function initStars() {
		FX.stars = Array.from({ length: 150 }, () => ({
			x: Math.random(), y: Math.random(), z: 0.2 + Math.random() * 0.8, tw: Math.random() * Math.PI * 2,
		}));
	}

	function currentPoint() {
		if (S.phase === 'idle' || !S.round) {
			return { t: 0, m: 1 };
		}
		const t = S.sim / 1000;
		return { t, m: Math.min(Math.exp(growth() * t), maxMult()) };
	}

	function step(dt) {
		if (S.phase === 'flying') {
			S.sim = realElapsed();
		}
		else if (S.phase === 'watching') {
			S.warp += dt * (S.speed - 1);
			S.sim = realElapsed() + S.warp;
			const crashT = timeTo(S.round.crashPoint);
			$('crashSkip').hidden = S.speed > 1 || crashT - S.sim < SKIP_AFTER_MS;
			if (S.sim >= crashT) {
				S.sim = crashT;
				finishWatching();
			}
		}
		renderReadout();
	}

	function frame(ts) {
		const dt = FX.last ? Math.min(64, ts - FX.last) : 16;
		FX.last = ts;
		if (S.game) {
			step(dt);
			draw(dt / 1000, ts);
		}
		requestAnimationFrame(frame);
	}

	function draw(dt, ts) {
		const canvas = $('crashCanvas');
		const dpr = window.devicePixelRatio || 1;
		const width = canvas.clientWidth;
		const height = canvas.clientHeight;
		if (!width || !height) {
			return;
		}
		if (canvas.width !== Math.round(width * dpr) || canvas.height !== Math.round(height * dpr)) {
			canvas.width = Math.round(width * dpr);
			canvas.height = Math.round(height * dpr);
		}
		const ctx = canvas.getContext('2d');
		ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

		// Тряска при взрыве
		if (ts < FX.shakeUntil) {
			const power = (FX.shakeUntil - ts) / 450 * 6;
			ctx.translate((Math.random() - 0.5) * power, (Math.random() - 0.5) * power);
		}

		const { t, m } = currentPoint();
		const g = growth();
		const moving = S.phase === 'flying' || S.phase === 'watching';

		// Масштаб плавно подстраивается под полёт, но ракета всегда в кадре
		const targetT = Math.max(8, t * 1.25 + 1);
		const targetM = Math.max(2, 1 + (m - 1) * 1.3);
		const k = Math.min(1, dt * 4);
		FX.view.t = Math.max(t * 1.05 + 0.5, FX.view.t + (targetT - FX.view.t) * k);
		FX.view.m = Math.max(1 + (m - 1) * 1.08 + 0.05, FX.view.m + (targetM - FX.view.m) * k);

		const pad = { left: 46, right: 30, top: 70, bottom: 28 };
		const plotW = width - pad.left - pad.right;
		const plotH = height - pad.top - pad.bottom;
		const x = seconds => pad.left + seconds / FX.view.t * plotW;
		const y = multiplier => height - pad.bottom - (multiplier - 1) / (FX.view.m - 1) * plotH;

		// Фон и звёзды: чем быстрее растёт множитель, тем быстрее летят звёзды
		ctx.clearRect(-10, -10, width + 20, height + 20);
		const sky = ctx.createLinearGradient(0, 0, 0, height);
		sky.addColorStop(0, '#0b0816');
		sky.addColorStop(1, S.phase === 'over' && !S.cashed ? '#1d0b12' : '#160f2a');
		ctx.fillStyle = sky;
		ctx.fillRect(-10, -10, width + 20, height + 20);
		const speed = moving ? 0.02 + Math.min(0.6, g * m * 0.35) : 0.006;
		for (const star of FX.stars) {
			star.x -= speed * star.z * dt;
			star.y += speed * 0.55 * star.z * dt;
			if (star.x < 0) {
				star.x += 1;
			}
			if (star.y > 1) {
				star.y -= 1;
			}
			star.tw += dt * 2;
			const alpha = 0.25 + star.z * 0.55 + Math.sin(star.tw) * 0.15;
			ctx.fillStyle = `rgba(241, 238, 251, ${clamp(alpha, 0.05, 1)})`;
			const size = star.z * 1.6;
			if (moving && speed > 0.08) {
				// на скорости звёзды вытягиваются в штрихи
				ctx.fillRect(star.x * width, star.y * height, size + speed * star.z * 40, size * 0.7);
			}
			else {
				ctx.fillRect(star.x * width, star.y * height, size, size);
			}
		}

		// Сетка множителей и секунд
		ctx.font = '600 11px Manrope, "Segoe UI", sans-serif';
		ctx.textBaseline = 'middle';
		ctx.textAlign = 'right';
		const steps = GRID_STEPS.filter(stepValue => stepValue < FX.view.m).slice(-4);
		for (const stepValue of [1, ...steps]) {
			ctx.strokeStyle = 'rgba(151, 144, 180, 0.13)';
			ctx.lineWidth = 1;
			ctx.beginPath();
			ctx.moveTo(pad.left, y(stepValue));
			ctx.lineTo(width - pad.right, y(stepValue));
			ctx.stroke();
			ctx.fillStyle = 'rgba(151, 144, 180, 0.9)';
			ctx.fillText(`${stepValue}×`, pad.left - 8, y(stepValue));
		}
		ctx.textAlign = 'center';
		ctx.textBaseline = 'top';
		const secondsStep = FX.view.t > 60 ? 20 : FX.view.t > 24 ? 10 : 5;
		for (let s = secondsStep; s < FX.view.t; s += secondsStep) {
			ctx.fillStyle = 'rgba(151, 144, 180, 0.6)';
			ctx.fillText(`${s}с`, x(s), height - pad.bottom + 8);
		}

		// Линия автовывода
		const auto = S.phase === 'flying' ? S.round.autoCashout : (S.phase === 'idle' ? autoCashout() : null);
		if (auto && auto > 1 && auto < FX.view.m) {
			ctx.setLineDash([6, 6]);
			ctx.strokeStyle = 'rgba(60, 232, 169, 0.6)';
			ctx.beginPath();
			ctx.moveTo(pad.left, y(auto));
			ctx.lineTo(width - pad.right, y(auto));
			ctx.stroke();
			ctx.setLineDash([]);
			ctx.fillStyle = '#3ce8a9';
			ctx.textAlign = 'left';
			ctx.textBaseline = 'bottom';
			ctx.fillText(`автовывод ${Number(auto).toFixed(2)}×`, pad.left + 6, y(auto) - 4);
		}

		const crashed = S.phase === 'over';
		// Траектория
		if (t > 0) {
			const points = 120;
			ctx.beginPath();
			ctx.moveTo(x(0), y(1));
			for (let i = 1; i <= points; i++) {
				const seconds = t * i / points;
				ctx.lineTo(x(seconds), y(Math.min(Math.exp(g * seconds), maxMult())));
			}
			const area = ctx.createLinearGradient(0, y(m), 0, y(1));
			area.addColorStop(0, crashed && !S.cashed ? 'rgba(255, 93, 93, 0.28)' : 'rgba(255, 79, 147, 0.26)');
			area.addColorStop(1, 'rgba(255, 79, 147, 0)');
			ctx.save();
			ctx.lineTo(x(t), y(1));
			ctx.closePath();
			ctx.fillStyle = area;
			ctx.fill();
			ctx.restore();

			ctx.beginPath();
			ctx.moveTo(x(0), y(1));
			for (let i = 1; i <= points; i++) {
				const seconds = t * i / points;
				ctx.lineTo(x(seconds), y(Math.min(Math.exp(g * seconds), maxMult())));
			}
			const stroke = ctx.createLinearGradient(x(0), 0, x(t), 0);
			stroke.addColorStop(0, '#ff4f93');
			stroke.addColorStop(1, crashed && !S.cashed ? '#ff5d5d' : '#ffc857');
			ctx.strokeStyle = stroke;
			ctx.lineWidth = 4;
			ctx.lineCap = 'round';
			ctx.lineJoin = 'round';
			ctx.shadowColor = crashed && !S.cashed ? 'rgba(255, 93, 93, 0.8)' : 'rgba(255, 140, 120, 0.8)';
			ctx.shadowBlur = 16;
			ctx.stroke();
			ctx.shadowBlur = 0;
		}

		// Где игрок забрал выигрыш: точка, подпись и парашют, который плавно опускается
		if (S.cashed) {
			const cx = x(S.cashed.t / 1000);
			const cy = y(S.cashed.m);
			ctx.fillStyle = '#3ce8a9';
			ctx.beginPath();
			ctx.arc(cx, cy, 6, 0, Math.PI * 2);
			ctx.fill();
			ctx.strokeStyle = 'rgba(60, 232, 169, 0.35)';
			ctx.lineWidth = 6;
			ctx.stroke();
			const drop = Math.min(46, Math.max(0, (S.sim - S.cashed.t) / 1000) * 10);
			ctx.font = '22px "Segoe UI Emoji", "Apple Color Emoji", "Noto Color Emoji", sans-serif';
			ctx.textAlign = 'center';
			ctx.textBaseline = 'middle';
			ctx.fillText('🪂', cx, cy - 26 + drop);
			drawPill(ctx, cx, cy + 22, `ТЫ ВЫШЕЛ ${times(S.cashed.m)}`, '#3ce8a9', '#062a1c');
		}

		// Ракета на кончике траектории, повёрнутая по касательной
		const tipX = x(t);
		const tipY = y(m);
		FX.tip = { x: tipX, y: tipY };
		const slopeX = plotW / FX.view.t;
		const slopeY = -g * m * plotH / (FX.view.m - 1);
		const targetAngle = S.phase === 'idle' ? -0.6 : Math.atan2(slopeY, slopeX);
		FX.angle += (targetAngle - FX.angle) * Math.min(1, dt * 8);

		if (moving && !reducedMotion) {
			// выхлоп
			for (let i = 0; i < 2; i++) {
				const back = FX.angle + Math.PI + (Math.random() - 0.5) * 0.5;
				const v = 50 + Math.random() * 60;
				FX.particles.push({
					x: tipX - Math.cos(FX.angle) * 16, y: tipY - Math.sin(FX.angle) * 16,
					vx: Math.cos(back) * v, vy: Math.sin(back) * v,
					life: 0, max: 0.6 + Math.random() * 0.5, size: 2 + Math.random() * 3,
					color: Math.random() < 0.5 ? '#ff8ab8' : '#9790b4', drag: 0.97, gravity: 0, grow: 6,
				});
			}
		}

		// Частицы: выхлоп и взрыв
		FX.particles = FX.particles.filter(p => (p.life += dt) < p.max);
		for (const p of FX.particles) {
			p.vx *= p.drag;
			p.vy = p.vy * p.drag + p.gravity * dt;
			p.x += p.vx * dt;
			p.y += p.vy * dt;
			const fade = 1 - p.life / p.max;
			ctx.globalAlpha = fade * 0.9;
			ctx.fillStyle = p.color;
			ctx.beginPath();
			ctx.arc(p.x, p.y, p.size + (p.grow || 0) * p.life, 0, Math.PI * 2);
			ctx.fill();
		}
		ctx.globalAlpha = 1;
		FX.rings = FX.rings.filter(r => (r.life += dt) < r.max);
		for (const r of FX.rings) {
			ctx.strokeStyle = `rgba(255, 200, 87, ${1 - r.life / r.max})`;
			ctx.lineWidth = 3;
			ctx.beginPath();
			ctx.arc(r.x, r.y, 10 + r.life / r.max * 70, 0, Math.PI * 2);
			ctx.stroke();
		}

		if (!FX.exploded) {
			drawRocket(ctx, tipX, tipY, FX.angle, moving, ts);
			if (S.phase === 'watching') {
				drawPill(ctx, tipX, tipY - 34, 'летит без тебя', 'rgba(255, 200, 87, 0.9)', '#2a1c00');
			}
		}
		else if (crashed && FX.particles.length === 0) {
			// после взрыва — след на месте падения
			ctx.fillStyle = S.cashed ? 'rgba(255, 200, 87, 0.9)' : 'rgba(255, 93, 93, 0.95)';
			ctx.beginPath();
			ctx.arc(tipX, tipY, 5, 0, Math.PI * 2);
			ctx.fill();
			ctx.font = '20px "Segoe UI Emoji", "Apple Color Emoji", "Noto Color Emoji", sans-serif';
			ctx.textAlign = 'center';
			ctx.textBaseline = 'middle';
			ctx.fillText('💥', tipX, tipY - 18);
		}
	}

	function drawPill(ctx, x, y, text, background, color) {
		ctx.font = '800 11px Manrope, "Segoe UI", sans-serif';
		const w = ctx.measureText(text).width + 16;
		// подпись не должна вылезать за края сцены
		const cx = clamp(x, w / 2 + 6, ctx.canvas.clientWidth - w / 2 - 6);
		const cy = clamp(y, 16, ctx.canvas.clientHeight - 16);
		ctx.fillStyle = background;
		ctx.beginPath();
		if (ctx.roundRect) {
			ctx.roundRect(cx - w / 2, cy - 10, w, 20, 10);
		}
		else {
			ctx.rect(cx - w / 2, cy - 10, w, 20);
		}
		ctx.fill();
		ctx.fillStyle = color;
		ctx.textAlign = 'center';
		ctx.textBaseline = 'middle';
		ctx.fillText(text, cx, cy + 0.5);
	}

	/** Ракета нарисована векторно, носом вдоль оси x; поворачивается по касательной к траектории. */
	function drawRocket(ctx, x, y, angle, burning, ts) {
		ctx.save();
		ctx.translate(x, y);
		ctx.rotate(angle);
		if (burning) {
			const flicker = 10 + Math.sin(ts / 40) * 3 + Math.random() * 5;
			const flame = ctx.createLinearGradient(-12, 0, -12 - flicker * 1.6, 0);
			flame.addColorStop(0, '#fff3c4');
			flame.addColorStop(0.35, '#ffc857');
			flame.addColorStop(1, 'rgba(255, 79, 147, 0)');
			ctx.fillStyle = flame;
			ctx.beginPath();
			ctx.moveTo(-11, -5);
			ctx.quadraticCurveTo(-12 - flicker * 1.6, 0, -11, 5);
			ctx.closePath();
			ctx.fill();
		}
		// стабилизаторы
		ctx.fillStyle = '#ff4f93';
		ctx.beginPath();
		ctx.moveTo(-6, -6);
		ctx.lineTo(-14, -13);
		ctx.lineTo(-11, -5);
		ctx.closePath();
		ctx.fill();
		ctx.beginPath();
		ctx.moveTo(-6, 6);
		ctx.lineTo(-14, 13);
		ctx.lineTo(-11, 5);
		ctx.closePath();
		ctx.fill();
		// корпус
		const body = ctx.createLinearGradient(0, -8, 0, 8);
		body.addColorStop(0, '#ffffff');
		body.addColorStop(1, '#c9c2e6');
		ctx.fillStyle = body;
		ctx.beginPath();
		ctx.moveTo(20, 0);
		ctx.quadraticCurveTo(12, -8, -11, -6.5);
		ctx.lineTo(-11, 6.5);
		ctx.quadraticCurveTo(12, 8, 20, 0);
		ctx.closePath();
		ctx.fill();
		// нос
		ctx.fillStyle = '#ff4f93';
		ctx.beginPath();
		ctx.moveTo(20, 0);
		ctx.quadraticCurveTo(15, -5.5, 11, -5.8);
		ctx.lineTo(11, 5.8);
		ctx.quadraticCurveTo(15, 5.5, 20, 0);
		ctx.closePath();
		ctx.fill();
		// иллюминатор
		ctx.fillStyle = '#3ce8a9';
		ctx.beginPath();
		ctx.arc(3, 0, 3.3, 0, Math.PI * 2);
		ctx.fill();
		ctx.strokeStyle = '#2a2242';
		ctx.lineWidth = 1.2;
		ctx.stroke();
		ctx.restore();
	}

	// ---------------------------------------------------------------- тексты на сцене

	let lastReadout = '';

	function renderReadout() {
		const { m } = currentPoint();
		let mult;
		let note;
		let could = '';
		if (S.phase === 'idle' || !S.round) {
			mult = times(1);
			note = 'Собери ставку и запускай';
		}
		else if (S.phase === 'flying') {
			mult = times(floor2(m));
			note = S.round.autoCashout
				? `Ставка ${money(S.round.stake)} · автовывод на ${times(S.round.autoCashout)}`
				: `Ставка ${money(S.round.stake)} в полёте`;
			$('crashBtn').textContent = `Забрать ${money(Math.floor(S.round.stake * floor2(m) * 100 + 1e-6) / 100)}`;
		}
		else if (S.phase === 'watching') {
			mult = times(floor2(m));
			note = `Ты забрал на ${times(S.cashed.m)} · ракета летит дальше без тебя`;
			could = `Сейчас мог бы забрать ${money(Math.floor(S.round.stake * floor2(m) * 100) / 100)}`;
		}
		else {
			mult = times(S.round.crashPoint);
			const best = Math.floor(S.round.stake * Number(S.round.crashPoint) * 100) / 100;
			if (S.cashed) {
				note = `Упала на ${times(S.round.crashPoint)} · ты вышел на ${times(S.cashed.m)}`;
				could = Number(S.round.crashPoint) > S.cashed.m + 0.001
					? `Максимум был ${money(best)} — ты взял ${money(S.round.payout)}`
					: 'Ты вышел на самом пике!';
			}
			else {
				note = `Упала на ${times(S.round.crashPoint)} · сгорело ${money(S.round.stake)}`;
				could = Number(S.round.crashPoint) > 1.0001 ? `Забрал бы до падения — до ${money(best)}` : 'Взорвалась прямо на старте';
			}
		}
		const key = `${mult}|${note}|${could}`;
		if (key === lastReadout) {
			return;
		}
		lastReadout = key;
		$('crashMult').textContent = mult;
		$('crashNote').textContent = note;
		$('crashCould').textContent = could;
		$('crashCould').hidden = !could;
	}

	// ---------------------------------------------------------------- полоса честности

	function renderFair() {
		const strip = $('fairStrip');
		const text = $('fairText');
		strip.classList.remove('is-ok', 'is-bad');
		const parts = [];
		if (S.phase === 'flying' && S.round.fairness) {
			parts.push(`Раунд №${S.round.fairness.nonce} зашифрован до ставки: SHA-256 <code>${esc(short(S.round.fairness.serverSeedHash))}</code>. Множитель уже выбран — сервер его не изменит`);
		}
		else {
			const last = lastFinishedRound();
			const check = last && S.verified.get(last.roundId);
			if (last && check) {
				if (check.ok === true) {
					strip.classList.add('is-ok');
					parts.push(`✓ Раунд №${last.fairness.nonce} честный: сид раскрыт, SHA-256 совпал, множитель ${times(check.point)} пересчитан в браузере`);
				}
				else if (check.ok === false) {
					strip.classList.add('is-bad');
					parts.push(`✕ Раунд №${last.fairness.nonce}: проверка не сошлась`);
				}
				else {
					parts.push('Проверка в этом браузере недоступна (нужен HTTPS)');
				}
			}
			if (S.nextSeedHash) {
				parts.push(`следующий раунд уже зашифрован: <code>${esc(short(S.nextSeedHash))}</code>`);
			}
		}
		text.innerHTML = parts.join(' · ') || 'Честная игра: хэш раунда показывается до ставки';
		renderFairValues();
	}

	function lastFinishedRound() {
		if (S.round && S.round.status !== 'FLYING' && S.round.fairness && S.round.fairness.serverSeed) {
			return S.round;
		}
		return S.recent.find(round => round.fairness && round.fairness.serverSeed) || null;
	}

	function renderFairValues() {
		const last = lastFinishedRound();
		const check = last && S.verified.get(last.roundId);
		const rows = [];
		if (last && check && check.hash) {
			const f = last.fairness;
			rows.push(['Раунд', `№${f.nonce}`]);
			rows.push(['Сид сервера (раскрыт)', f.serverSeed]);
			rows.push(['SHA-256 сида, объявленный заранее', f.serverSeedHash]);
			rows.push(['SHA-256, посчитанный браузером', check.hash]);
			rows.push(['Сообщение (твой сид:номер)', check.message]);
			rows.push(['HMAC-SHA256', check.hmac]);
			rows.push(['Первые 52 бита (h)', check.h]);
			rows.push(['Комиссия', `${Number(f.houseEdge) * 100}%`]);
			rows.push(['Множитель по формуле', `${times(check.point)} ${check.ok ? '✓ совпал с полётом' : '✕ не совпал'}`]);
		}
		if (S.nextSeedHash) {
			rows.push(['Следующий раунд: SHA-256 сида', S.nextSeedHash]);
		}
		$('fairValues').innerHTML = rows.map(([k, v]) => `<div><dt>${esc(k)}</dt><dd><code>${esc(v)}</code></dd></div>`).join('')
			|| '<p class="empty">Сыграй раунд — здесь появятся все числа для проверки.</p>';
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
		const prizeId = S.round && S.round.prize ? S.round.prize.itemId : null;
		box.innerHTML = inventory.map(item => cardHtml(item, {
			attrs: `data-id="${item.id}" aria-pressed="${S.selected.has(item.id)}"`,
			extraClass: (S.selected.has(item.id) ? ' is-selected' : '') + (item.id === prizeId && S.phase !== 'flying' ? ' is-prize' : '')
				+ priceTick(`i${item.id}`, item.price),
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

	/** Главная кнопка: "Запустить ракету" — или "Забрать", пока ракета летит со ставкой. */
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
			hint.textContent = 'Жми «Забрать», пока ракета не взорвалась — на выигрыш сразу купится скин';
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
			? `Долетит до ${times(auto)} — получишь скин примерно на ${money(Math.floor(stake * auto * 100) / 100)}`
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
			const delta = cashed ? Number(round.payout) - Number(round.stake) : -Number(round.stake);
			const check = S.verified.get(round.roundId);
			const badge = !check ? '' : check.ok === true
				? '<em class="flight__ok" title="Множитель пересчитан в браузере">✓</em>'
				: check.ok === false ? '<em class="flight__bad" title="Проверка не сошлась">✕</em>' : '';
			const what = cashed
				? (round.prize ? `вышел ${times(round.cashoutMultiplier)} → ${esc(round.prize.title)}` : `вышел ${times(round.cashoutMultiplier)}`)
				: 'не успел';
			return `<div class="flight${cashed ? ' is-cashed' : ''}" title="${esc(round.stakeLabel)}">
				<b>${times(round.crashPoint)}</b>
				<span>${what}</span>
				<i>${delta >= 0 ? '+' : '−'}${money(Math.abs(delta))}</i>${badge}
			</div>`;
		}).join('');
	}

	function applyState(view, { initial = false } = {}) {
		S.game = view.game;
		S.recent = view.recent;
		S.nextSeedHash = view.nextSeedHash;
		syncRound(view.game.crash, { initial });
		renderHud(run());
		renderProgress(view.game);
		renderInventory();
		renderBalanceRow();
		renderStakeSlot();
		renderRecent();
		renderControls();
		renderReadout();
		renderFair();
		verifyRecent();
		if (!run().active) {
			setTimeout(() => showEnd(run()), 1800);
		}
	}

	async function refresh() {
		try {
			applyState(await api('/api/crash/state'));
		}
		catch (e) {
			/* следующее обновление попробует ещё раз */
		}
	}

	// ---------------------------------------------------------------- действия игрока

	function stakeChanged() {
		$('selectNone').disabled = S.selected.size === 0;
		renderStakeSlot();
		renderControls();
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
					clientSeed: S.clientSeed,
				}),
			});
			S.selected.clear();
			S.balancePart = 0;
			S.busy = false;
			applyState(view);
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
			applyState(view);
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

		$('crashSkip').addEventListener('click', () => {
			S.speed = SKIP_SPEED;
			$('crashSkip').hidden = true;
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

		$('clientSeedNew').addEventListener('click', () => {
			newClientSeed();
			toast('Сид обновлён: следующие раунды будут считаться с ним');
		});

		// Цены обновились: пока ракета не в воздухе, перечитываем инвентарь
		window.addEventListener('fantik:prices', () => {
			if (S.game && run().active && S.phase !== 'flying' && !S.busy) {
				refresh();
			}
		});
	}

	async function init() {
		loadClientSeed();
		initStars();
		bind();
		requestAnimationFrame(frame);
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
