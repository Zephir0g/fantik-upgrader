package dev.fantik.game.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Итог дробления.
 *
 * @param newItemIds скины, появившиеся вместо раздробленных
 * @param toBalance  разница, которую не удалось добрать скинами, — зачислена на баланс
 */
public record SplitResult(List<Long> newItemIds, BigDecimal toBalance, GameStateView state) {
}
