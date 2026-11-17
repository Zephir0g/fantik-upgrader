package dev.fantik.game.dto;

import java.math.BigDecimal;
import java.util.List;

import dev.fantik.market.PriceService;
import dev.fantik.progress.ProgressViews;

/**
 * Полное состояние забега для страниц апгрейдера, "Креша" и магазина.
 *
 * @param crash    летящий раунд "Креша", а если такого нет — последний завершённый; {@code null},
 *                 если в этом забеге ракету ещё не запускали
 * @param profile  уровень и опыт игрока (общие для всех забегов)
 * @param unlocked достижения, открытые с прошлого ответа, — для всплывающих уведомлений
 */
public record GameStateView(
		RunView run,
		List<ItemView> inventory,
		List<UpgradeView> history,
		Rules rules,
		PriceService.FeedStatus feed,
		CrashView crash,
		ProgressViews.Profile profile,
		List<ProgressViews.Unlock> unlocked) {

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
