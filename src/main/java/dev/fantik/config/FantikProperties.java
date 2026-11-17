package dev.fantik.config;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Все настройки игры и источников цен ({@code fantik.*} в application.yml). */
@ConfigurationProperties(prefix = "fantik")
public record FantikProperties(Market market, Game game, Crash crash, Steam steam) {

	public record Market(
			boolean autoRefresh,
			Duration refreshInterval,
			List<String> providers,
			String skinportUrl,
			String marketCsgoUrl,
			String catalogUrl,
			Duration catalogMaxAge,
			String cacheDir,
			BigDecimal maxReferenceDeviation) {
	}

	/**
	 * @param goals                цели "Рогалика" в долларах
	 * @param steamGoalMultipliers цели режима "Свой инвентарь": во сколько раз вырастить стоимость инвентаря
	 * @param splitParts           на сколько частей можно раздробить скин
	 * @param splitMinPiece        минимальная цена одной части при дроблении
	 * @param maxInventoryItems    потолок размера инвентаря (дробление и покупка не дадут его превысить)
	 */
	public record Game(
			List<BigDecimal> goals,
			List<BigDecimal> steamGoalMultipliers,
			BigDecimal minChance,
			BigDecimal maxChance,
			int maxStakeItems,
			List<Integer> splitParts,
			BigDecimal splitMinPiece,
			int maxInventoryItems,
			BigDecimal steamHouseEdge,
			List<Difficulty> difficulties) {

		public Optional<Difficulty> difficulty(String id) {
			return difficulties.stream().filter(d -> d.id().equals(id)).findFirst();
		}
	}

	/** Пресет режима "Рогалик": стартовый бюджет и комиссия казино. */
	public record Difficulty(String id, String title, String tagline, BigDecimal startBudget, BigDecimal houseEdge) {
	}

	/**
	 * Правила "Креша".
	 *
	 * @param growthPerSecond показатель роста множителя: m(t) = e^(growth * t), t в секундах
	 * @param maxMultiplier   потолок: долетевшая до него ракета сама отдаёт выигрыш
	 * @param minAutoCashout  самый маленький множитель, на который можно поставить автовывод
	 */
	public record Crash(double growthPerSecond, BigDecimal maxMultiplier, BigDecimal minAutoCashout) {
	}

	public record Steam(int maxItems, int maxPages) {
	}
}
