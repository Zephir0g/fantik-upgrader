package dev.fantik.game.dto;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/**
 * @param itemIds скины, которые нужно раздробить
 * @param parts   на сколько частей делится каждый (допустимые значения — в {@code fantik.game.split-parts})
 */
public record SplitRequest(@NotEmpty @Size(max = 50) List<Long> itemIds, @Min(2) @Max(100) int parts) {
}
