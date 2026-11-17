package dev.fantik.market;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;

/**
 * Источник справочных ("якорных") цен — спокойной оценки стоимости предмета, а не цены конкретного лота.
 * Живая цена рынка — это самый дешёвый лот, и у редко продающихся скинов она скачет в сотни раз,
 * когда дешёвый лот выкупили. Якорь не даёт таким выбросам попасть в игру.
 */
public interface ReferencePriceProvider {

	String title();

	/** Как часто перечитывать справочные цены. Они меняются медленно, частить незачем. */
	Duration referenceInterval();

	/** Справочные цены в USD: market_hash_name -> цена. Бросает исключение, если источник недоступен. */
	Map<String, BigDecimal> fetchReferencePrices();
}
