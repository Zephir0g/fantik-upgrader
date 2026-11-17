package dev.fantik.game.dto;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Заявка на апгрейд.
 *
 * @param itemIds        предметы из инвентаря, которые идут в ставку
 * @param balanceAmount  сколько добавить в ставку с баланса
 * @param target         рыночное имя желаемого скина
 * @param expectedChance шанс, который видел игрок; если из-за движения цен реальный шанс
 *                       заметно другой, апгрейд не выполняется
 */
public record UpgradeRequest(
		@Size(max = 100) List<Long> itemIds,
		@DecimalMin("0") BigDecimal balanceAmount,
		@NotBlank String target,
		BigDecimal expectedChance) {
}
