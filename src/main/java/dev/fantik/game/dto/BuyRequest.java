package dev.fantik.game.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.NotBlank;

/**
 * @param target        рыночное имя скина с витрины
 * @param expectedPrice цена, которую видел игрок: если скин успел подорожать, покупка не пройдёт
 */
public record BuyRequest(@NotBlank String target, BigDecimal expectedPrice) {
}
