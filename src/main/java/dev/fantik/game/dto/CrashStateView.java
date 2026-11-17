package dev.fantik.game.dto;

import java.util.List;

/**
 * Состояние страницы "Креша".
 *
 * @param game   забег целиком; текущий или последний раунд лежит в {@code game.crash()}
 * @param recent завершённые раунды этого забега, от новых к старым
 */
public record CrashStateView(GameStateView game, List<CrashView> recent) {
}
