package dev.fantik.market;

import java.util.List;

/**
 * Публикуется после каждой попытки обновить цены (в том числе неудачной — тогда в
 * {@code feed.lastError} причина). Уходит в браузеры по SSE.
 */
public record PricesUpdatedEvent(SteamGame game, PriceService.FeedStatus feed, int changed,
		List<PriceService.Mover> movers) {
}
