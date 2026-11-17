package dev.fantik.market;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.fantik.market.SkinportPriceProvider.Item;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** Когда сервис цен меняет рынок, а когда остаётся на текущем. Без сети и с ручными часами. */
class PriceServiceTest {

	/** Источник-заглушка: отдаёт тысячу позиций по одной цене или падает по команде. */
	private static final class FakeProvider implements PriceProvider {

		private final String id;
		private Duration minInterval = Duration.ZERO;
		private boolean failing;
		private BigDecimal price = BigDecimal.TEN;
		private String extraItem;
		private int calls;

		private FakeProvider(String id) {
			this.id = id;
		}

		@Override
		public String id() {
			return id;
		}

		@Override
		public String title() {
			return id.toUpperCase();
		}

		@Override
		public Duration minInterval() {
			return minInterval;
		}

		@Override
		public Map<String, BigDecimal> fetchPrices() {
			calls++;
			if (failing) {
				throw new IllegalStateException("down");
			}
			Map<String, BigDecimal> prices = new HashMap<>();
			for (int i = 0; i < 1000; i++) {
				prices.put("item-" + i, price);
			}
			if (extraItem != null) {
				prices.put(extraItem, price);
			}
			return prices;
		}
	}

	/** Справочные цены: по умолчанию пусто, то есть якорь ни на что не влияет. */
	private static final class FakeReference implements ReferencePriceProvider {

		private final Map<String, BigDecimal> prices = new HashMap<>();
		private boolean failing;
		private int calls;

		@Override
		public String title() {
			return "REFERENCE";
		}

		@Override
		public Duration referenceInterval() {
			return Duration.ofMinutes(5);
		}

		@Override
		public Map<String, BigDecimal> fetchReferencePrices() {
			calls++;
			if (failing) {
				throw new IllegalStateException("reference down");
			}
			Map<String, BigDecimal> result = new HashMap<>(prices);
			for (int i = 0; result.size() < 1000; i++) {
				result.put("unrelated-" + i, BigDecimal.ONE);
			}
			return result;
		}
	}

	private static final class ManualClock extends Clock {

		private Instant now = Instant.parse("2026-01-01T12:00:00Z");

		void advance(Duration step) {
			now = now.plus(step);
		}

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}
	}

	@TempDir
	Path cacheDir;

	private final JsonMapper json = JsonMapper.builder().build();
	private final ManualClock clock = new ManualClock();
	private final FakeProvider main = new FakeProvider("main");
	private final FakeProvider backup = new FakeProvider("backup");
	private final FakeReference reference = new FakeReference();
	private PriceService prices;

	@BeforeEach
	void setUp() {
		prices = newService();
	}

	private PriceService newService() {
		return newService(null);
	}

	private PriceService newService(BigDecimal unanchoredMax) {
		SkinCatalog emptyCatalog = new SkinCatalog(new HttpFetcher(), json, "http://unused.invalid", Duration.ofDays(7),
				cacheDir);
		return new PriceService(List.of(backup, main), reference, emptyCatalog, json,
				new PriceService.Settings(List.of("main", "backup"), new BigDecimal("2.0"), unanchoredMax, cacheDir,
						Duration.ofSeconds(60), "/seed/reference-prices.json.gz"),
				clock);
	}

	@Test
	void anExpensiveLotWithoutAReferencePriceIsNotTrusted() {
		// Так у Dota 2: обычный предмет, выставленный одним лотом за сотни тысяч долларов
		reference.prices.put("item-1", new BigDecimal("500"));
		main.price = new BigDecimal("600");
		PriceService capped = newService(new BigDecimal("50"));

		capped.refresh();

		assertThat(capped.price("item-1")).hasValue(new BigDecimal("600.00"));
		assertThat(capped.price("item-2")).isEmpty();
	}

	@Test
	void cheapLotsWithoutAReferencePriceStay() {
		PriceService capped = newService(new BigDecimal("50"));

		capped.refresh();

		assertThat(capped.price("item-2")).hasValue(new BigDecimal("10.00"));
	}

	@Test
	void startsWithTheFirstConfiguredProvider() {
		assertThat(prices.refresh()).isPresent();

		assertThat(prices.status().source()).isEqualTo("main");
		assertThat(prices.status().ready()).isTrue();
		assertThat(prices.price("item-7")).hasValue(new BigDecimal("10.00"));
		assertThat(backup.calls).isZero();
	}

	@Test
	void fallsBackImmediatelyWhenThereIsNoDataAtAll() {
		main.failing = true;

		assertThat(prices.refresh()).isPresent();

		assertThat(prices.status().source()).isEqualTo("backup");
	}

	@Test
	void keepsTheCurrentMarketThroughAShortOutage() {
		prices.refresh();
		main.failing = true;
		clock.advance(Duration.ofMinutes(1));

		assertThat(prices.refresh()).isEmpty();

		assertThat(prices.status().source()).isEqualTo("main");
		assertThat(prices.status().lastError()).contains("down");
		assertThat(backup.calls).isZero();
	}

	@Test
	void switchesMarketOnlyAfterPricesGoStaleAndThenStaysThere() {
		prices.refresh();
		main.failing = true;
		clock.advance(Duration.ofMinutes(11));

		assertThat(prices.refresh()).isPresent();
		assertThat(prices.status().source()).isEqualTo("backup");

		// Основной источник ожил, но резервный работает — скакать обратно незачем
		main.failing = false;
		int mainCallsBefore = main.calls;
		clock.advance(Duration.ofMinutes(1));
		prices.refresh();

		assertThat(prices.status().source()).isEqualTo("backup");
		assertThat(main.calls).isEqualTo(mainCallsBefore);
	}

	@Test
	void doesNotPollAProviderMoreOftenThanItAllows() {
		main.minInterval = Duration.ofMinutes(5);
		prices.refresh();

		clock.advance(Duration.ofMinutes(1));
		assertThat(prices.refresh()).isEmpty();
		assertThat(main.calls).isEqualTo(1);
		assertThat(prices.status().lastError()).isNull();
		assertThat(prices.status().refreshIntervalMs()).isEqualTo(Duration.ofMinutes(5).toMillis());

		clock.advance(Duration.ofMinutes(4));
		assertThat(prices.refresh()).isPresent();
		assertThat(main.calls).isEqualTo(2);
	}

	@Test
	void remembersPreviousPriceWhenItChanges() {
		prices.refresh();
		main.price = new BigDecimal("12.345");
		clock.advance(Duration.ofMinutes(1));

		PriceService.Refresh refresh = prices.refresh().orElseThrow();

		assertThat(refresh.changed()).isEqualTo(1000);
		assertThat(prices.quote("item-1")).hasValueSatisfying(quote -> {
			assertThat(quote.price()).isEqualByComparingTo("12.35");
			assertThat(quote.previous()).isEqualByComparingTo("10");
		});
	}

	@Test
	void afterRestartCachedPricesAreServedUntilAProviderAnswers() {
		prices.refresh();
		main.failing = true;
		backup.failing = true;

		PriceService restarted = newService();
		restarted.load();

		assertThat(restarted.status().ready()).isTrue();
		assertThat(restarted.status().fromCache()).isTrue();
		assertThat(restarted.price("item-1")).hasValue(new BigDecimal("10.00"));
		assertThat(restarted.refresh()).isEmpty();
		assertThat(restarted.price("item-1")).hasValue(new BigDecimal("10.00"));
	}

	@Test
	void livePriceCannotDriftFarFromTheReferencePrice() {
		// Настоящий случай: M4A4 | Griffin (WW) стоил $5.21, дешёвый лот выкупили — "цена" стала $1017.73
		reference.prices.put("item-1", new BigDecimal("4.38"));
		main.price = new BigDecimal("1017.73");

		prices.refresh();

		// потолок: 4.38 * 2 + 0.10
		assertThat(prices.price("item-1")).hasValue(new BigDecimal("8.86"));
		// у предмета без справочной цены якоря нет
		assertThat(prices.price("item-2")).hasValue(new BigDecimal("1017.73"));
	}

	@Test
	void suspiciouslyCheapListingIsLiftedToTheReferenceFloor() {
		reference.prices.put("item-1", new BigDecimal("1000"));
		main.price = new BigDecimal("5");

		prices.refresh();

		// пол: 1000 / 2 - 0.10
		assertThat(prices.price("item-1")).hasValue(new BigDecimal("499.90"));
	}

	@Test
	void pricesInsideTheCorridorAreLeftAlone() {
		reference.prices.put("item-1", new BigDecimal("8"));

		prices.refresh();

		assertThat(prices.price("item-1")).hasValue(new BigDecimal("10.00"));
	}

	@Test
	void referenceOutageKeepsTheLastKnownAnchorsAndIsNotRetriedEveryTick() {
		reference.prices.put("item-1", new BigDecimal("4.38"));
		prices.refresh();
		reference.failing = true;
		main.price = new BigDecimal("1017.73");

		clock.advance(Duration.ofMinutes(1));
		prices.refresh();
		assertThat(reference.calls).isEqualTo(1);

		clock.advance(Duration.ofMinutes(5));
		prices.refresh();
		assertThat(reference.calls).isEqualTo(2);
		assertThat(prices.price("item-1")).hasValue(new BigDecimal("8.86"));
	}

	@Test
	void freshReferencePricesSurviveARestartWithoutAnotherRequest() {
		reference.prices.put("item-1", new BigDecimal("4.38"));
		prices.refresh();
		assertThat(reference.calls).isEqualTo(1);

		clock.advance(Duration.ofMinutes(1));
		PriceService restarted = newService();
		restarted.load();
		main.price = new BigDecimal("1017.73");
		restarted.refresh();

		// Якорь взят из кэша на диске, а к источнику справочных цен после перезапуска не ходили
		assertThat(reference.calls).isEqualTo(1);
		assertThat(restarted.price("item-1")).hasValue(new BigDecimal("8.86"));
	}

	@Test
	void onAnEmptyCacheTheAnchorStartsFromTheBundledSnapshot() {
		reference.failing = true;
		PriceService fresh = newService();
		fresh.load();

		// AK-47 | Redline (Field-Tested) есть в снимке; лот за $5000 — заведомый выброс
		main.price = new BigDecimal("5000");
		main.extraItem = "AK-47 | Redline (Field-Tested)";
		fresh.refresh();

		assertThat(fresh.price("AK-47 | Redline (Field-Tested)"))
				.hasValueSatisfying(price -> assertThat(price).isLessThan(new BigDecimal("200")));
		// у предмета, которого нет в снимке, якоря нет
		assertThat(fresh.price("item-1")).hasValue(new BigDecimal("5000.00"));
	}

	@Test
	void skinportListingAboveSuggestedPriceIsNotTreatedAsTheMarketPrice() {
		// Единственный завышенный лот: настоящая ситуация с MP7 | Groundwater (Well-Worn)
		assertThat(SkinportPriceProvider.priceOf(new Item("x", new BigDecimal("20.22"), new BigDecimal("2.76"))))
				.isEqualByComparingTo("2.76");
		assertThat(SkinportPriceProvider.priceOf(new Item("x", new BigDecimal("22.96"), new BigDecimal("29.26"))))
				.isEqualByComparingTo("22.96");
		assertThat(SkinportPriceProvider.priceOf(new Item("x", null, new BigDecimal("8.37"))))
				.isEqualByComparingTo("8.37");
		assertThat(SkinportPriceProvider.priceOf(new Item("x", new BigDecimal("5"), null)))
				.isEqualByComparingTo("5");
	}
}
