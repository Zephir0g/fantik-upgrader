package dev.fantik.game.dto;

import java.math.BigDecimal;

/**
 * Раунд "Креша" глазами браузера. Пока ракета летит, {@code crashPoint} и {@code serverSeed} равны
 * {@code null}: их знает только сервер, а игроку виден лишь {@code serverSeedHash}. После раунда
 * сид раскрывается, и браузер сам проверяет хэш и пересчитывает множитель.
 *
 * <p>Множитель во время полёта браузер считает сам по {@code startedAtMs}, {@code serverNowMs}
 * (чтобы свериться с часами сервера) и {@code growthPerSecond}.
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
		BigDecimal crashPoint,
		Fairness fairness,
		Prize prize) {

	/** Всё, что нужно, чтобы пересчитать точку падения. {@code serverSeed} — только после раунда. */
	public record Fairness(String serverSeedHash, String serverSeed, String clientSeed, Long nonce,
			BigDecimal houseEdge) {
	}

	/** Скин, купленный на выигрыш, и сдача на баланс. */
	public record Prize(Long itemId, String name, String title, String subtitle, String wear, String image,
			String rarityColor, BigDecimal price, BigDecimal change) {
	}
}
