package dev.fantik.market;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

import org.springframework.context.ApplicationEventPublisher;

/**
 * Витрина одной игры: предметы из справочника, у которых сейчас есть цена, отсортированные по ней.
 * Индекс неизменяемый и целиком подменяется после каждого обновления цен. Экземпляры создаёт
 * {@link Markets} — по одному на {@link SteamGame}.
 */
public class MarketService {

	public record Page(List<MarketItem> items, int total, int page, int pages) {
	}

	private record Index(List<MarketItem> sorted, Map<String, MarketItem> byName) {
	}

	private final SteamGame game;
	private final Catalog catalog;
	private final PriceService prices;
	private final ApplicationEventPublisher events;

	private volatile Index index = new Index(List.of(), Map.of());

	public MarketService(SteamGame game, Catalog catalog, PriceService prices, ApplicationEventPublisher events) {
		this.game = game;
		this.catalog = catalog;
		this.prices = prices;
		this.events = events;
	}

	/** Справочник и цены с диска, затем индекс витрины. Сеть не трогает. */
	public void load() {
		catalog.load();
		prices.load();
		rebuild();
	}

	public SteamGame game() {
		return game;
	}

	/** Один такт обновления: справочник (если устарел), цены, индекс, событие для браузеров. */
	public void refresh() {
		catalog.ensureFresh();
		Optional<PriceService.Refresh> refresh = prices.refresh();
		rebuild();
		events.publishEvent(new PricesUpdatedEvent(game,
				prices.status(),
				refresh.map(PriceService.Refresh::changed).orElse(0),
				refresh.map(PriceService.Refresh::movers).orElse(List.of())));
	}

	public boolean isReady() {
		return !index.sorted().isEmpty();
	}

	public int size() {
		return index.sorted().size();
	}

	public PriceService.FeedStatus feed() {
		return prices.status();
	}

	/** Скины, сильнее всего изменившиеся в цене за последнее обновление (для бегущей строки). */
	public List<PriceService.Mover> lastMovers() {
		return prices.lastMovers();
	}

	/** Скин с витрины по рыночному имени. */
	public Optional<MarketItem> find(String marketHashName) {
		return Optional.ofNullable(index.byName().get(marketHashName));
	}

	/** Цена любого предмета игры, в том числе не с витрины (кейсы, наклейки из инвентаря Steam). */
	public Optional<PriceService.Quote> quote(String marketHashName) {
		return prices.quote(marketHashName);
	}

	public Page search(String query, BigDecimal minPrice, BigDecimal maxPrice, String category, boolean descending,
			int page, int size) {
		List<MarketItem> all = index.sorted();
		int from = minPrice == null ? 0 : lowerBound(all, minPrice);
		int to = maxPrice == null ? all.size() : upperBound(all, maxPrice);
		String[] tokens = query == null || query.isBlank()
				? new String[0]
				: query.toLowerCase(Locale.ROOT).trim().split("\\s+");
		boolean anyCategory = category == null || category.isBlank();

		List<MarketItem> matched = new ArrayList<>();
		for (int i = from; i < to; i++) {
			MarketItem item = all.get(i);
			if ((anyCategory || category.equals(item.meta().category())) && matches(item, tokens)) {
				matched.add(item);
			}
		}
		if (descending) {
			Collections.reverse(matched);
		}
		int pageSize = Math.max(1, Math.min(size, 100));
		int pages = (matched.size() + pageSize - 1) / pageSize;
		int safePage = Math.max(0, page);
		int start = Math.min(safePage * pageSize, matched.size());
		int end = Math.min(start + pageSize, matched.size());
		return new Page(List.copyOf(matched.subList(start, end)), matched.size(), safePage, pages);
	}

	/** Случайный скин с ценой в отрезке [min, max]. */
	public Optional<MarketItem> randomInRange(BigDecimal minPrice, BigDecimal maxPrice, Random random) {
		List<MarketItem> all = index.sorted();
		int from = lowerBound(all, minPrice);
		int to = upperBound(all, maxPrice);
		if (from >= to) {
			return Optional.empty();
		}
		return Optional.of(all.get(from + random.nextInt(to - from)));
	}

	/** Самый дорогой скин не дороже заданной цены. */
	public Optional<MarketItem> priciestAtMost(BigDecimal maxPrice) {
		List<MarketItem> all = index.sorted();
		int at = upperBound(all, maxPrice) - 1;
		return at < 0 ? Optional.empty() : Optional.of(all.get(at));
	}

	/** Случайные скины для бегущей строки, пока настоящих изменений цен ещё не было. */
	public List<MarketItem> showcase(int count, BigDecimal minPrice, Random random) {
		List<MarketItem> all = index.sorted();
		int from = lowerBound(all, minPrice);
		if (from >= all.size()) {
			return List.of();
		}
		List<MarketItem> picks = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			picks.add(all.get(from + random.nextInt(all.size() - from)));
		}
		return picks;
	}

	private void rebuild() {
		Map<String, SkinMeta> skins = catalog.all();
		List<MarketItem> sorted = new ArrayList<>(skins.size());
		for (SkinMeta meta : skins.values()) {
			prices.quote(meta.marketHashName()).ifPresent(quote -> sorted.add(new MarketItem(
					meta, quote.price(), quote.previous(), meta.marketHashName().toLowerCase(Locale.ROOT))));
		}
		sorted.sort(Comparator.comparing(MarketItem::price).thenComparing(MarketItem::name));
		Map<String, MarketItem> byName = new HashMap<>(sorted.size() * 2);
		sorted.forEach(item -> byName.put(item.name(), item));
		this.index = new Index(List.copyOf(sorted), byName);
	}

	private static boolean matches(MarketItem item, String[] tokens) {
		for (String token : tokens) {
			if (!item.searchKey().contains(token)) {
				return false;
			}
		}
		return true;
	}

	/** Индекс первого элемента с ценой >= price. */
	private static int lowerBound(List<MarketItem> sorted, BigDecimal price) {
		int lo = 0;
		int hi = sorted.size();
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (sorted.get(mid).price().compareTo(price) < 0) {
				lo = mid + 1;
			}
			else {
				hi = mid;
			}
		}
		return lo;
	}

	/** Индекс первого элемента с ценой > price. */
	private static int upperBound(List<MarketItem> sorted, BigDecimal price) {
		int lo = 0;
		int hi = sorted.size();
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (sorted.get(mid).price().compareTo(price) <= 0) {
				lo = mid + 1;
			}
			else {
				hi = mid;
			}
		}
		return lo;
	}
}
