package dev.fantik.game.dto;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Забег глазами интерфейса. {@code netWorth} — капитал: баланс, инвентарь по текущим ценам и
 * ставка, которая прямо сейчас летит в "Креше" ({@code inPlay}); у завершённого забега —
 * зафиксированный итог.
 */
public record RunView(
		Long id,
		String mode,
		String modeTitle,
		String difficultyTitle,
		String status,
		String statusTitle,
		boolean active,
		BigDecimal goal,
		BigDecimal startWorth,
		BigDecimal balance,
		BigDecimal inventoryValue,
		BigDecimal inPlay,
		BigDecimal netWorth,
		BigDecimal peakWorth,
		BigDecimal houseEdge,
		int upgrades,
		int wins,
		String steamName,
		long startedAtMs,
		Long finishedAtMs,
		String game,
		String gameTitle) {

	/** Прогресс к цели в процентах, 0..100. */
	public int progressPercent() {
		if (goal.signum() <= 0) {
			return 0;
		}
		return netWorth.multiply(BigDecimal.valueOf(100)).divide(goal, 0, RoundingMode.DOWN).min(BigDecimal.valueOf(100))
				.intValue();
	}

	/** Комиссия казино в процентах для подписи, например "3". */
	public String houseEdgePercent() {
		return houseEdge.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString();
	}
}
