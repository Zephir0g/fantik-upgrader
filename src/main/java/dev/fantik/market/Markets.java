package dev.fantik.market;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import dev.fantik.config.FantikProperties;
import jakarta.annotation.PostConstruct;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Рынки всех игр. Каждый собран из своего справочника, своих прайс-листов (market.csgo.com или
 * market.dota2.net плюс Skinport) и своего кэша на диске; лимит Skinport у них общий.
 */
@Component
public class Markets {

	private final Map<SteamGame, MarketService> markets = new EnumMap<>(SteamGame.class);

	public Markets(HttpFetcher http, JsonMapper json, FantikProperties properties, ApplicationEventPublisher events) {
		FantikProperties.Market config = properties.market();
		Path root = Path.of(config.cacheDir());
		SkinportGate skinportGate = new SkinportGate(root.resolve("skinport-retry-after.txt"));
		for (SteamGame game : SteamGame.values()) {
			FantikProperties.Feed feed = config.feed(game);
			boolean cs2 = game == SteamGame.CS2;
			// Кэш CS2 остаётся там, где был до появления Dota 2
			Path dir = cs2 ? root : root.resolve(game.code());
			Catalog catalog = cs2
					? new SkinCatalog(http, json, feed.catalogUrl(), feed.catalogMaxAge(), dir)
					: new DotaCatalog(http, json, feed.catalogUrl(), feed.catalogMaxAge(), dir);
			TmMarketPriceProvider market = new TmMarketPriceProvider(http, json, cs2 ? "marketcsgo" : "marketdota",
					URI.create(feed.marketUrl()).getHost(), feed.marketUrl());
			SkinportPriceProvider skinport = new SkinportPriceProvider(http, json, feed.skinportUrl(), skinportGate);
			PriceService prices = new PriceService(List.of(market, skinport), skinport, catalog, json,
					new PriceService.Settings(feed.providers(), config.maxReferenceDeviation(), feed.unanchoredMax(),
							dir, config.refreshInterval(),
							cs2 ? "/seed/reference-prices.json.gz" : "/seed/dota2-reference-prices.json.gz"),
					Clock.systemUTC());
			markets.put(game, new MarketService(game, catalog, prices, events));
		}
	}

	@PostConstruct
	void load() {
		markets.values().forEach(MarketService::load);
	}

	public MarketService of(SteamGame game) {
		return markets.get(game == null ? SteamGame.CS2 : game);
	}

	public Collection<MarketService> all() {
		return markets.values();
	}
}
