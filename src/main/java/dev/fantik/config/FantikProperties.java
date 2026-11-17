package dev.fantik.config;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import dev.fantik.market.SteamGame;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Все настройки игры и источников цен ({@code fantik.*} в application.yml). */
@ConfigurationProperties(prefix = "fantik")
public record FantikProperties(Market market, Game game, Crash crash, Steam steam) {

/**
	 * Рынки. Общие настройки — здесь, источники цен и справочник — у каждой игры свои.
	 *
	 * @param cacheDir              кэш CS2 лежит прямо в нём, кэш Dota 2 — в подпапке dota2
	 * @param maxReferenceDeviation во сколько раз живая цена может уйти от справочной цены Skinport
	 */
	public record Market(
			boolean autoRefresh,
			Duration refreshInterval,
			String cacheDir,
			BigDecimal maxReferenceDeviation,
			Feed cs2,
			Feed dota2) {

		public Feed feed(SteamGame game) {
			return game == SteamGame.DOTA2 ? dota2 : cs2;
		}
	}

	/**
	 * Источники одной игры.
	 *
	 * @param providers     порядок источников живых цен: первый — основной
	 * @param marketUrl     прайс-лист market.csgo.com / market.dota2.net
	 * @param skinportUrl   прайс-лист Skinport: резервные живые цены и справочные цены для якоря
	 * @param catalogUrl    справочник предметов (названия, редкость, картинки)
	 * @param catalogMaxAge как часто перечитывать справочник
	 * @param unanchoredMax потолок цены предмета, для которого нет справочной цены; пусто — без потолка
	 */
	public record Feed(
			List<String> providers,
			String marketUrl,
			String skinportUrl,
			String catalogUrl,
			Duration catalogMaxAge,
			BigDecimal unanchoredMax) {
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
