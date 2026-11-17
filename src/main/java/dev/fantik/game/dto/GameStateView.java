package dev.fantik.game.dto;

import java.math.BigDecimal;
import java.util.List;

import dev.fantik.market.PriceService;

/**
 * Полное состояние забега для страниц апгрейдера и "Креша".
 *
 * @param crash летящий раунд "Креша", а если такого нет — последний завершённый; {@code null},
 *              если в этом забеге ракету ещё не запускали
 */
public record GameStateView(
		RunView run,
		List<ItemView> inventory,
		List<UpgradeView> history,
		Rules rules,
		PriceService.FeedStatus feed,
		CrashView crash) {

	/**
	 * Ограничения действий — фронтенд по ним заранее подсвечивает недоступные цели и варианты дробления.
	 *
	 * @param splitParts    на сколько частей можно раздробить скин
	 * @param splitMinPiece минимальная цена одной части
	 */
	public record Rules(BigDecimal minChance, BigDecimal maxChance, int maxStakeItems, List<Integer> splitParts,
			BigDecimal splitMinPiece) {
	}
}
