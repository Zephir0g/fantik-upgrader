package dev.fantik.game.dto;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;

/**
 * Запуск ракеты.
 *
 * @param itemIds       предметы из инвентаря, которые идут в ставку
 * @param balanceAmount сколько добавить в ставку с баланса
 * @param autoCashout   множитель автовывода; {@code null} — забирать вручную
 */
public record CrashStartRequest(
		@Size(max = 100) List<Long> itemIds,
		@DecimalMin("0") BigDecimal balanceAmount,
		BigDecimal autoCashout) {
}
