package dev.fantik.game.dto;

import java.math.BigDecimal;

/** Итог покупки с баланса: какой предмет появился в инвентаре и сколько за него списано. */
public record BuyResult(Long itemId, BigDecimal price, GameStateView state) {
}
