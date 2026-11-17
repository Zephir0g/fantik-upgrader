package dev.fantik.market;

import java.math.BigDecimal;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.json.JsonMapper;

/**
 * Публичный прайс-лист площадок одной сети: market.csgo.com для CS2 и market.dota2.net для Dota 2
 * (формат один и тот же, ключ не нужен). Обновляется примерно раз в минуту.
 */
public class TmMarketPriceProvider implements PriceProvider {

	private final HttpFetcher http;
	private final JsonMapper json;
	private final String id;
	private final String title;
	private final URI url;

	public TmMarketPriceProvider(HttpFetcher http, JsonMapper json, String id, String title, String url) {
		this.http = http;
		this.json = json;
		this.id = id;
		this.title = title;
		this.url = URI.create(url);
	}

	@Override
	public String id() {
		return id;
	}

	@Override
	public String title() {
		return title;
	}

	@Override
	public Map<String, BigDecimal> fetchPrices() {
		Payload payload = http.get(url, "gzip", body -> json.readValue(body, Payload.class));
		if (payload == null || !Boolean.TRUE.equals(payload.success()) || payload.items() == null) {
			throw new IllegalStateException(title + " returned an empty price list");
		}
		Map<String, BigDecimal> prices = new HashMap<>(payload.items().size() * 2);
		for (Item item : payload.items()) {
			if (item.name() != null && item.price() != null && item.price().signum() > 0) {
				prices.merge(item.name(), item.price(), BigDecimal::min);
			}
		}
		return prices;
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Payload(Boolean success, List<Item> items) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Item(@JsonProperty("market_hash_name") String name, BigDecimal price) {
	}
}
