package dev.fantik.market;

import java.math.BigDecimal;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.fantik.config.FantikProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Публичный прайс-лист market.csgo.com (без ключа), обновляется примерно раз в минуту. */
@Component
public class MarketCsgoPriceProvider implements PriceProvider {

	private final HttpFetcher http;
	private final JsonMapper json;
	private final URI url;

	public MarketCsgoPriceProvider(HttpFetcher http, JsonMapper json, FantikProperties properties) {
		this.http = http;
		this.json = json;
		this.url = URI.create(properties.market().marketCsgoUrl());
	}

	@Override
	public String id() {
		return "marketcsgo";
	}

	@Override
	public String title() {
		return "market.csgo.com";
	}

	@Override
	public Map<String, BigDecimal> fetchPrices() {
		Payload payload = http.get(url, "gzip", body -> json.readValue(body, Payload.class));
		if (payload == null || !Boolean.TRUE.equals(payload.success()) || payload.items() == null) {
			throw new IllegalStateException("market.csgo.com returned an empty price list");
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
