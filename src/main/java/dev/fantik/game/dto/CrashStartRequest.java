package dev.fantik.game.dto;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Запуск ракеты.
 *
 * @param itemIds       предметы из инвентаря, которые идут в ставку
 * @param balanceAmount сколько добавить в ставку с баланса
 * @param autoCashout   множитель автовывода; {@code null} — забирать вручную
 * @param clientSeed    сид игрока для доказуемой честности; {@code null} — сервер придумает сам
 */
public record CrashStartRequest(
		@Size(max = 100) List<Long> itemIds,
		@DecimalMin("0") BigDecimal balanceAmount,
		BigDecimal autoCashout,
		@Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String clientSeed) {
}
