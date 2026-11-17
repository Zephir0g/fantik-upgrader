package dev.fantik.market;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Живые цены всех предметов одной игры ({@link SteamGame}): у CS2 и Dota 2 свои экземпляры.
 *
 * <p><b>Один рынок за раз.</b> Рынки оценивают один и тот же скин по-разному, поэтому смена источника —
 * это скачок капитала у игрока. Пока текущий источник отвечает, сервис остаётся на нём; другой
 * подключается, только если данные не обновлялись дольше {@link #SWITCH_AFTER}. Порядок из настроек
 * решает, с кого начать и кого пробовать следующим.
 *
 * <p><b>Якорь.</b> Живая цена — это самый дешёвый лот, и у редких скинов она прыгает в сотни раз.
 * Поэтому каждая цена удерживается в коридоре вокруг справочной цены ({@link ReferencePriceProvider}):
 * не дальше чем в {@code fantik.market.max-reference-deviation} раз. Предмету без справочной цены
 * можно запретить стоить больше {@code unanchored-max}: у неликвидной косметики Dota 2 единственный
 * лот бывает выставлен за сотни тысяч долларов.
 */
public class PriceService {

	private static final Logger log = LoggerFactory.getLogger(PriceService.class);

	private static final Duration SWITCH_AFTER = Duration.ofMinutes(10);
	private static final Duration SNAPSHOT_EVERY = Duration.ofMinutes(5);
	private static final int MIN_PLAUSIBLE_SIZE = 1000;
	private static final int MAX_MOVERS = 40;
	private static final BigDecimal CENT = new BigDecimal("0.01");
	private static final BigDecimal MOVER_MIN_PRICE = BigDecimal.ONE;
	/** Запас к коридору, чтобы копеечные предметы не упирались в него из-за округления до цента. */
	private static final BigDecimal ANCHOR_SLACK = new BigDecimal("0.10");

	/** Текущая цена и цена до последнего изменения ({@code null}, если ещё не менялась). */
	public record Quote(BigDecimal price, BigDecimal previous) {
	}

	/** Скин, изменившийся в цене за последнее обновление. */
	public record Mover(String name, BigDecimal price, BigDecimal previous, double changePct) {
	}

	/** Итог одного успешного обновления. */
	public record Refresh(int total, int changed, List<Mover> movers) {
	}

	/** Состояние ленты цен для интерфейса. */
	public record FeedStatus(
			boolean ready,
			String source,
			String sourceTitle,
			long updatedAtMs,
			int priced,
			boolean fromCache,
			String lastError,
			long refreshIntervalMs) {
	}

	record Snapshot(String source, String sourceTitle, long updatedAtMs, Map<String, BigDecimal> prices,
			Map<String, BigDecimal> reference, Long referenceUpdatedAtMs) {
	}

	/**
	 * Настройки одного рынка.
	 *
	 * @param order          порядок источников из настроек: первый — основной
	 * @param maxDeviation   во сколько раз живая цена может уйти от справочной; null или <= 1 — без якоря
	 * @param unanchoredMax  потолок цены предмета без справочной цены; null — без потолка
	 * @param seedResource   снимок справочных цен, вшитый в jar: с него стартует якорь, пока Skinport не ответил
	 */
	public record Settings(List<String> order, BigDecimal maxDeviation, BigDecimal unanchoredMax, Path cacheDir,
			Duration refreshInterval, String seedResource) {
	}

	private final Map<String, PriceProvider> providers;
	private final List<String> order;
	private final ReferencePriceProvider referenceProvider;
	private final BigDecimal maxDeviation;
	private final BigDecimal unanchoredMax;
	private final String seedResource;
	private final Catalog catalog;
	private final JsonMapper json;
	private final Path snapshotFile;
	private final long tickIntervalMs;
	private final Clock clock;

	private final ConcurrentHashMap<String, Quote> quotes = new ConcurrentHashMap<>();
	private final Map<String, Long> lastAttemptMs = new HashMap<>();
	private volatile Map<String, BigDecimal> reference = Map.of();
	private volatile String source;
	private volatile String sourceTitle;
	private volatile long updatedAtMs;
	private volatile boolean fromCache;
	private volatile String lastError;
	private volatile List<Mover> lastMovers = List.of();
	private long lastReferenceAttemptMs;
	private long referenceUpdatedAtMs;
	private long lastSnapshotMs;

	/**
	 * @param referenceProvider источник справочных цен; null — якорь только по вшитому снимку
	 * @param clock             в тестах время двигается вручную
	 */
	public PriceService(List<PriceProvider> providers, ReferencePriceProvider referenceProvider, Catalog catalog,
			JsonMapper json, Settings settings, Clock clock) {
		this.providers = providers.stream().collect(Collectors.toMap(PriceProvider::id, Function.identity()));
		this.order = settings.order();
		BigDecimal deviation = settings.maxDeviation();
		boolean anchoring = deviation != null && deviation.compareTo(BigDecimal.ONE) > 0;
		this.maxDeviation = anchoring ? deviation : null;
		this.unanchoredMax = anchoring ? settings.unanchoredMax() : null;
		this.referenceProvider = anchoring ? referenceProvider : null;
		this.seedResource = settings.seedResource();
		this.catalog = catalog;
		this.json = json;
		this.snapshotFile = settings.cacheDir().resolve("prices.json");
		this.tickIntervalMs = settings.refreshInterval().toMillis();
		this.clock = clock;
	}

	/** Цены и справочные цены с диска (или из вшитого снимка). Сеть не трогает. */
	public void load() {
		readSnapshotFile();
		if (maxDeviation != null && reference.isEmpty()) {
			seedReference();
		}
	}

	private void readSnapshotFile() {
		if (!Files.isRegularFile(snapshotFile)) {
			return;
		}
		try {
			Snapshot snapshot = json.readValue(snapshotFile.toFile(), Snapshot.class);
			snapshot.prices().forEach((name, price) -> quotes.put(name, new Quote(price, null)));
			if (snapshot.reference() != null && !snapshot.reference().isEmpty()) {
				this.reference = Map.copyOf(snapshot.reference());
				// Свежие справочные цены после перезапуска заново не запрашиваем
				this.referenceUpdatedAtMs = snapshot.referenceUpdatedAtMs() == null ? 0
						: snapshot.referenceUpdatedAtMs();
				this.lastReferenceAttemptMs = referenceUpdatedAtMs;
			}
			this.source = snapshot.source();
			this.sourceTitle = snapshot.sourceTitle();
			this.updatedAtMs = snapshot.updatedAtMs();
			this.fromCache = true;
			log.info("Prices loaded from disk cache: {} items ({})", quotes.size(), sourceTitle);
		}
		catch (RuntimeException e) {
			log.warn("Cannot read price cache {}: {}", snapshotFile, e.getMessage());
		}
	}

	/**
	 * Один такт обновления. Пусто, если обновлять было рано (источник ограничивает частоту)
	 * или никто не ответил — тогда причина в {@link FeedStatus#lastError()}.
	 */
	public synchronized Optional<Refresh> refresh() {
		long now = clock.millis();
		refreshReferenceIfDue(now);

		boolean stale = quotes.isEmpty() || now - updatedAtMs > SWITCH_AFTER.toMillis();
		List<PriceProvider> candidates = candidates();
		String failure = null;
		boolean attempted = false;

		for (int i = 0; i < candidates.size(); i++) {
			PriceProvider provider = candidates.get(i);
			if (i > 0 && !stale) {
				break; // есть свежие данные — рынок не меняем
			}
			if (now - lastAttemptMs.getOrDefault(provider.id(), 0L) < provider.minInterval().toMillis()) {
				continue; // источник просит не опрашивать его так часто
			}
			lastAttemptMs.put(provider.id(), now);
			attempted = true;
			try {
				Map<String, BigDecimal> fresh = provider.fetchPrices();
				if (fresh.size() < MIN_PLAUSIBLE_SIZE) {
					throw new IllegalStateException("suspiciously short price list: " + fresh.size());
				}
				Refresh refresh = apply(provider, fresh);
				this.lastError = null;
				saveSnapshotIfDue();
				log.info("Prices refreshed from {}: {} items, {} changed",
						provider.title(), refresh.total(), refresh.changed());
				return Optional.of(refresh);
			}
			catch (RuntimeException e) {
				failure = provider.title() + ": " + e.getMessage();
				log.warn("Price provider {} is unavailable: {}", provider.title(), e.getMessage());
			}
		}
		if (attempted) {
			this.lastError = failure;
		}
		return Optional.empty();
	}

	public Optional<Quote> quote(String marketHashName) {
		return Optional.ofNullable(quotes.get(marketHashName));
	}

	public Optional<BigDecimal> price(String marketHashName) {
		return quote(marketHashName).map(Quote::price);
	}

	public List<Mover> lastMovers() {
		return lastMovers;
	}

	public FeedStatus status() {
		PriceProvider current = source == null ? null : providers.get(source);
		long interval = current == null ? tickIntervalMs
				: Math.max(tickIntervalMs, current.minInterval().toMillis());
		return new FeedStatus(!quotes.isEmpty(), source, sourceTitle, updatedAtMs, quotes.size(), fromCache,
				lastError, interval);
	}

	/**
	 * Удерживает цену в коридоре вокруг справочной: от ref / k до ref * k (плюс небольшой запас).
	 * Без справочной цены или с выключенным якорем возвращает цену как есть.
	 */
	BigDecimal anchor(String marketHashName, BigDecimal rawPrice) {
		BigDecimal ref = maxDeviation == null ? null : reference.get(marketHashName);
		if (ref == null) {
			return rawPrice;
		}
		BigDecimal upper = ref.multiply(maxDeviation).add(ANCHOR_SLACK);
		BigDecimal lower = ref.divide(maxDeviation, 4, RoundingMode.HALF_UP).subtract(ANCHOR_SLACK).max(CENT);
		return rawPrice.max(lower).min(upper);
	}

	/**
	 * Первый запуск или пустой кэш: берём снимок из jar. Он стареет, но коридор якоря широкий (в разы),
	 * а без якоря на витрину попадают лоты с ценой в сотни раз выше настоящей.
	 */
	private void seedReference() {
		if (seedResource == null) {
			return;
		}
		try (InputStream resource = PriceService.class.getResourceAsStream(seedResource)) {
			if (resource == null) {
				return;
			}
			Map<String, BigDecimal> seed = json.readValue(new GZIPInputStream(resource),
					new TypeReference<Map<String, BigDecimal>>() {
					});
			this.reference = Map.copyOf(seed);
			log.info("Reference prices seeded from {}: {} items", seedResource, seed.size());
		}
		catch (IOException | RuntimeException e) {
			log.warn("Cannot read bundled reference prices: {}", e.getMessage());
		}
	}

	/** Справочные цены меняются медленно; неудача не страшна — остаются прежние. */
	private void refreshReferenceIfDue(long now) {
		if (referenceProvider == null
				|| now - lastReferenceAttemptMs < referenceProvider.referenceInterval().toMillis()) {
			return;
		}
		lastReferenceAttemptMs = now;
		try {
			Map<String, BigDecimal> fresh = referenceProvider.fetchReferencePrices();
			if (fresh.size() < MIN_PLAUSIBLE_SIZE) {
				throw new IllegalStateException("suspiciously short price list: " + fresh.size());
			}
			this.reference = Map.copyOf(fresh);
			this.referenceUpdatedAtMs = now;
			log.info("Reference prices refreshed from {}: {} items", referenceProvider.title(), fresh.size());
		}
		catch (RuntimeException e) {
			log.warn("Reference prices from {} are unavailable ({}), keeping the previous {} items",
					referenceProvider.title(), e.getMessage(), reference.size());
		}
	}

	/**
	 * Кого опрашивать и в каком порядке. Первым идёт источник, на котором сервис уже работает;
	 * после перезапуска (данные только из кэша) — первый из настроек, чтобы изменённый порядок
	 * в application.yml вступал в силу.
	 */
	private List<PriceProvider> candidates() {
		List<PriceProvider> result = new ArrayList<>();
		if (!fromCache && source != null && order.contains(source) && providers.containsKey(source)) {
			result.add(providers.get(source));
		}
		for (String id : order) {
			PriceProvider provider = providers.get(id);
			if (provider == null) {
				log.warn("Unknown price provider in fantik.market.providers: {}", id);
			}
			else if (!result.contains(provider)) {
				result.add(provider);
			}
		}
		return result;
	}

	private Refresh apply(PriceProvider provider, Map<String, BigDecimal> fresh) {
		// При смене рынка "изменится" почти всё — это не движение цены, такие скачки в ленту не идут
		boolean sameSource = provider.id().equals(source);
		List<Mover> movers = new ArrayList<>();
		int changed = 0;
		for (Map.Entry<String, BigDecimal> entry : fresh.entrySet()) {
			if (unanchoredMax != null && entry.getValue().compareTo(unanchoredMax) > 0
					&& !reference.containsKey(entry.getKey())) {
				continue; // проверить цену не с чем, а такой лот слишком дорог, чтобы верить ему на слово
			}
			BigDecimal price = anchor(entry.getKey(), entry.getValue()).setScale(2, RoundingMode.HALF_UP).max(CENT);
			Quote old = quotes.get(entry.getKey());
			if (old == null) {
				quotes.put(entry.getKey(), new Quote(price, null));
			}
			else if (old.price().compareTo(price) != 0) {
				quotes.put(entry.getKey(), new Quote(price, old.price()));
				changed++;
				// В ленту идут только скины с витрины: наклейки и брелоки игроку не интересны
				if (sameSource && price.compareTo(MOVER_MIN_PRICE) >= 0 && catalog.find(entry.getKey()).isPresent()) {
					double pct = price.subtract(old.price()).doubleValue() / old.price().doubleValue() * 100.0;
					movers.add(new Mover(entry.getKey(), price, old.price(), pct));
				}
			}
		}
		movers.sort(Comparator.comparingDouble((Mover m) -> Math.abs(m.changePct())).reversed());
		List<Mover> top = List.copyOf(movers.subList(0, Math.min(MAX_MOVERS, movers.size())));
		if (!top.isEmpty()) {
			this.lastMovers = top;
		}
		this.source = provider.id();
		this.sourceTitle = provider.title();
		this.updatedAtMs = clock.millis();
		this.fromCache = false;
		return new Refresh(fresh.size(), changed, top);
	}

	private void saveSnapshotIfDue() {
		long now = clock.millis();
		if (now - lastSnapshotMs < SNAPSHOT_EVERY.toMillis()) {
			return;
		}
		try {
			Map<String, BigDecimal> prices = new HashMap<>(quotes.size() * 2);
			quotes.forEach((name, quote) -> prices.put(name, quote.price()));
			Files.createDirectories(snapshotFile.getParent());
			json.writeValue(snapshotFile.toFile(),
					new Snapshot(source, sourceTitle, updatedAtMs, prices, reference, referenceUpdatedAtMs));
			lastSnapshotMs = now;
		}
		catch (IOException | RuntimeException e) {
			log.warn("Cannot save price cache: {}", e.getMessage());
		}
	}
}
