package dev.fantik.market;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.fantik.config.FantikProperties;
import dev.fantik.market.HttpFetcher.HttpStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.MappingIterator;
import tools.jackson.databind.json.JsonMapper;

/**
 * Публичный прайс-лист Skinport (без ключа). Играет две роли: резервный источник живых цен и
 * источник справочных цен ({@code suggested_price}), к которым привязываются цены основного рынка.
 *
 * <p>Отдаётся только в Brotli, кэшируется на их стороне на 5 минут и ограничен 8 запросами за
 * 5 минут, поэтому скачанный прайс-лист переиспользуется для обеих ролей и перечитывается не чаще
 * раза в 5 минут. За превышение лимита Skinport банит примерно на полчаса и продлевает бан каждым
 * новым запросом — поэтому срок из {@code Retry-After} соблюдается и переживает перезапуск.
 */
@Component
public class SkinportPriceProvider implements PriceProvider, ReferencePriceProvider {

	private static final Logger log = LoggerFactory.getLogger(SkinportPriceProvider.class);

	private static final Duration MIN_INTERVAL = Duration.ofMinutes(5);
	/**
	 * Справочные цены нужны только как якорь и меняются медленно. Редкий опрос — ещё и страховка:
	 * Skinport считает запросы по IP, и стоит двум программам с одного адреса зайти к нему в одни
	 * пять минут, как обе получают бан на час.
	 */
	private static final Duration REFERENCE_INTERVAL = Duration.ofMinutes(30);
	private static final int TOO_MANY_REQUESTS = 429;

	private record Listing(Map<String, BigDecimal> prices, Map<String, BigDecimal> suggested, long fetchedAtMs) {
	}

	private final HttpFetcher http;
	private final JsonMapper json;
	private final URI url;
	private final Path backoffFile;
	private Listing lastListing;
	private Long blockedUntilMs;

	public SkinportPriceProvider(HttpFetcher http, JsonMapper json, FantikProperties properties) {
		this.http = http;
		this.json = json;
		this.url = URI.create(properties.market().skinportUrl());
		this.backoffFile = Path.of(properties.market().cacheDir(), "skinport-retry-after.txt");
	}

	@Override
	public String id() {
		return "skinport";
	}

	@Override
	public String title() {
		return "Skinport";
	}

	@Override
	public Duration minInterval() {
		return MIN_INTERVAL;
	}

	@Override
	public Duration referenceInterval() {
		return REFERENCE_INTERVAL;
	}

	@Override
	public Map<String, BigDecimal> fetchPrices() {
		return listing().prices();
	}

	@Override
	public Map<String, BigDecimal> fetchReferencePrices() {
		return listing().suggested();
	}

	private synchronized Listing listing() {
		long now = System.currentTimeMillis();
		if (lastListing != null && now - lastListing.fetchedAtMs() < MIN_INTERVAL.toMillis()) {
			return lastListing;
		}
		long blockedUntil = blockedUntil();
		if (now < blockedUntil) {
			throw new IllegalStateException(
					"rate limited, next attempt in " + ((blockedUntil - now) / 60_000 + 1) + " min");
		}
		try {
			lastListing = download(now);
			return lastListing;
		}
		catch (HttpStatusException e) {
			if (e.status() == TOO_MANY_REQUESTS) {
				long pauseMs = e.retryAfterSeconds() == null ? MIN_INTERVAL.toMillis()
						: Math.max(MIN_INTERVAL.toMillis(), e.retryAfterSeconds() * 1000);
				block(now + pauseMs);
			}
			throw e;
		}
	}

	private long blockedUntil() {
		if (blockedUntilMs == null) {
			long stored = 0;
			try {
				if (Files.isRegularFile(backoffFile)) {
					stored = Long.parseLong(Files.readString(backoffFile).trim());
				}
			}
			catch (IOException | NumberFormatException e) {
				log.warn("Cannot read {}: {}", backoffFile, e.getMessage());
			}
			blockedUntilMs = stored;
		}
		return blockedUntilMs;
	}

	private void block(long untilMs) {
		blockedUntilMs = untilMs;
		try {
			Files.createDirectories(backoffFile.getParent());
			Files.writeString(backoffFile, Long.toString(untilMs));
		}
		catch (IOException e) {
			log.warn("Cannot save {}: {}", backoffFile, e.getMessage());
		}
	}

	private Listing download(long now) {
		return http.get(url, "br", body -> {
			Map<String, BigDecimal> prices = new HashMap<>(64_000);
			Map<String, BigDecimal> suggested = new HashMap<>(64_000);
			try (MappingIterator<Item> items = json.readerFor(Item.class).readValues(body)) {
				while (items.hasNext()) {
					Item item = items.next();
					if (item.name() == null) {
						continue;
					}
					// Фазы Doppler приходят отдельными строками с одним именем — оставляем самую дешёвую
					BigDecimal price = priceOf(item);
					if (price != null && price.signum() > 0) {
						prices.merge(item.name(), price, BigDecimal::min);
					}
					if (item.suggestedPrice() != null && item.suggestedPrice().signum() > 0) {
						suggested.merge(item.name(), item.suggestedPrice(), BigDecimal::min);
					}
				}
			}
			return new Listing(prices, suggested, now);
		});
	}

	/**
	 * Живая цена предмета — минимальное активное предложение, но не выше рекомендованной цены площадки.
	 * У неликвидных скинов единственный лот бывает завышен в разы (MP7 | Groundwater: лот за $20
	 * при рекомендованной $2.76), и без этого потолка такой лот считался бы рыночной ценой.
	 */
	static BigDecimal priceOf(Item item) {
		if (item.minPrice() == null) {
			return item.suggestedPrice();
		}
		return item.suggestedPrice() == null ? item.minPrice() : item.minPrice().min(item.suggestedPrice());
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Item(
			@JsonProperty("market_hash_name") String name,
			@JsonProperty("min_price") BigDecimal minPrice,
			@JsonProperty("suggested_price") BigDecimal suggestedPrice) {
	}
}
