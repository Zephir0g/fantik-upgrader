package dev.fantik.game.dto;

import java.util.List;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

public record SellRequest(@NotEmpty @Size(max = 2000) List<Long> itemIds) {
}
