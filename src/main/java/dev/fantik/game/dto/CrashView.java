package dev.fantik.game.dto;

import java.math.BigDecimal;

/**
 * Раунд "Креша" глазами браузера. Пока ракета летит, {@code crashPoint} равен {@code null}:
 * точку падения знает только сервер. Множитель браузер считает сам по {@code startedAtMs},
 * {@code serverNowMs} (чтобы свериться с часами сервера) и {@code growthPerSecond}.
 */
public record CrashView(
		Long roundId,
		String status,
		BigDecimal stake,
		String stakeLabel,
		long startedAtMs,
		long serverNowMs,
		double growthPerSecond,
		BigDecimal maxMultiplier,
		BigDecimal autoCashout,
		BigDecimal cashoutMultiplier,
		BigDecimal payout,
		BigDecimal crashPoint) {
}
