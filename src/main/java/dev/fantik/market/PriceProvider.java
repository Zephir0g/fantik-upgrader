package dev.fantik.market;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;

/** Источник рыночных цен. Чтобы подключить новый рынок, достаточно ещё одного бина с этим интерфейсом. */
public interface PriceProvider {

	/** Идентификатор для {@code fantik.market.providers}. */
	String id();

	/** Название для интерфейса. */
	String title();

	/** Актуальные цены в USD: market_hash_name -> цена. Бросает исключение, если источник недоступен. */
	Map<String, BigDecimal> fetchPrices();

	/** Как часто источник разрешает себя опрашивать (лимит запросов или кэш на его стороне). */
	default Duration minInterval() {
		return Duration.ZERO;
	}
}
