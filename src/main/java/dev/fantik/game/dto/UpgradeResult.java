package dev.fantik.game.dto;

import java.math.BigDecimal;

/**
 * Итог вращения. {@code roll} — число в [0, 1): апгрейд удался, если оно меньше {@code chance}.
 * По нему же фронтенд ставит стрелку рулетки, так что анимация не может "соврать".
 */
public record UpgradeResult(
		boolean success,
		BigDecimal roll,
		BigDecimal chance,
		BigDecimal stake,
		TargetView target,
		Long wonItemId,
		GameStateView state) {
}
