package dev.fantik.web;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import dev.fantik.game.SkinName;
import dev.fantik.game.dto.TargetView;
import dev.fantik.market.MarketService;
import dev.fantik.market.Markets;
import dev.fantik.market.PriceService;
import dev.fantik.market.SteamGame;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Витрина предметов и состояние ленты цен; у каждой игры ({@code ?game=cs2|dota2}) свои. */
@RestController
@RequestMapping("/api/market")
public class MarketApiController {

	public record TargetPage(List<TargetView> items, int total, int page, int pages) {
	}

	/** Строка бегущей ленты: изменение цены за последнее обновление (или просто цена, если изменений не было). */
	public record TickerEntry(String name, String label, BigDecimal price, Double changePct) {

		static TickerEntry of(String name, BigDecimal price, Double changePct) {
			SkinName parsed = SkinName.parse(name);
			String label = parsed.subtitle().isEmpty() ? parsed.title() : parsed.title() + " | " + parsed.subtitle();
			if (parsed.stattrak()) {
				label = "ST " + label;
			}
			if (parsed.wear() != null) {
				label += " (" + parsed.wear() + ")";
			}
			return new TickerEntry(name, label, price, changePct);
		}

		public static List<TickerEntry> ofMovers(List<PriceService.Mover> movers) {
			return movers.stream().map(m -> of(m.name(), m.price(), m.changePct())).toList();
		}
	}

	public record Ticker(PriceService.FeedStatus feed, List<TickerEntry> entries) {
	}

	private static final BigDecimal SHOWCASE_MIN_PRICE = new BigDecimal("5");

	private final Markets markets;

	public MarketApiController(Markets markets) {
		this.markets = markets;
	}

	@GetMapping("/targets")
	public TargetPage targets(
			@RequestParam(defaultValue = "cs2") String game,
			@RequestParam(required = false) String q,
			@RequestParam(required = false) BigDecimal min,
			@RequestParam(required = false) BigDecimal max,
			@RequestParam(required = false) String category,
			@RequestParam(defaultValue = "asc") String sort,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "36") int size) {
		MarketService.Page result = markets.of(SteamGame.fromCode(game))
				.search(q, min, max, category, "desc".equalsIgnoreCase(sort), page, size);
		return new TargetPage(result.items().stream().map(TargetView::of).toList(), result.total(), result.page(),
				result.pages());
	}

	/** Один скин по рыночному имени — чтобы обновить цену уже выбранной цели. */
	@GetMapping("/item")
	public ResponseEntity<TargetView> item(@RequestParam(defaultValue = "cs2") String game, @RequestParam String name) {
		return markets.of(SteamGame.fromCode(game)).find(name).map(TargetView::of).map(ResponseEntity::ok)
				.orElseGet(() -> ResponseEntity.notFound().build());
	}

	@GetMapping("/ticker")
	public Ticker ticker(@RequestParam(defaultValue = "cs2") String game) {
		MarketService market = markets.of(SteamGame.fromCode(game));
		List<PriceService.Mover> movers = market.lastMovers();
		List<TickerEntry> entries = movers.isEmpty()
				? market.showcase(30, SHOWCASE_MIN_PRICE, ThreadLocalRandom.current()).stream()
						.map(item -> TickerEntry.of(item.name(), item.price(), null))
						.toList()
				: TickerEntry.ofMovers(movers);
		return new Ticker(market.feed(), entries);
	}
}
