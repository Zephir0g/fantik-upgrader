package dev.fantik.web;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.fantik.game.GameException;
import dev.fantik.game.GameService;
import dev.fantik.game.dto.RunView;
import dev.fantik.market.SteamGame;
import dev.fantik.progress.AchievementService;
import dev.fantik.progress.ProgressViews;
import dev.fantik.steam.SteamImportException;
import dev.fantik.steam.SteamInventoryClient;
import dev.fantik.steam.SteamInventoryClient.SteamInventory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Страницы на Thymeleaf: старт, апгрейдер, креш, магазин, достижения, история забегов. */
@Controller
public class PageController {

	/** Сводка по всем забегам игрока для шапки истории. */
	public record Career(int runs, int won, BigDecimal bestPeak, int upgrades, int upgradesWon) {
	}

	/** Заголовок и подзаголовок заглушки "нет забега" для каждой игровой вкладки. */
	private static final Map<String, String[]> NO_RUN_COPY = Map.of(
			"play", new String[] { "Апгрейдер", "Ставишь скины и крутишь рулетку, чтобы забрать скин подороже." },
			"crash", new String[] { "Креш", "Ракета набирает множитель, пока не взорвётся. Успел забрать — получил скин." },
			"shop", new String[] { "Магазин", "Покупка и продажа скинов за фантики по живым рыночным ценам." });

	private final GameService game;
	private final AchievementService achievements;
	private final SteamInventoryClient steam;

	public PageController(GameService game, AchievementService achievements, SteamInventoryClient steam) {
		this.game = game;
		this.achievements = achievements;
		this.steam = steam;
	}

	@GetMapping("/")
	public String index(@CurrentPlayer String playerId, Model model) {
		Optional<RunView> current = game.overview(playerId);
		model.addAttribute("activeRun", current.filter(RunView::active).orElse(null));
		addStartOptions(model);
		model.addAttribute("steamMultipliers",
				game.steamGoalMultipliers().stream().map(m -> m.stripTrailingZeros().toPlainString()).toList());
		model.addAttribute("steamEdgePercent",
				game.steamHouseEdge().multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString());
		return "index";
	}

	@GetMapping("/play")
	public String play(@CurrentPlayer String playerId, Model model) {
		return gamePage(playerId, "play", model);
	}

	@GetMapping("/crash")
	public String crash(@CurrentPlayer String playerId, Model model) {
		return gamePage(playerId, "crash", model);
	}

	@GetMapping("/shop")
	public String shop(@CurrentPlayer String playerId, Model model) {
		return gamePage(playerId, "shop", model);
	}

	@GetMapping("/achievements")
	public String achievementsPage(@CurrentPlayer String playerId, Model model) {
		List<ProgressViews.Entry> entries = achievements.catalog(playerId);
		model.addAttribute("groups", List.of(
				new Group("Апгрейдер", entries.stream().filter(e -> "upgrade".equals(e.group())).toList()),
				new Group("Креш", entries.stream().filter(e -> "crash".equals(e.group())).toList()),
				new Group("Инвентарь", entries.stream().filter(e -> "inventory".equals(e.group())).toList()),
				new Group("Забеги", entries.stream().filter(e -> "run".equals(e.group())).toList())));
		return "achievements";
	}

	/** Группа достижений на странице. */
	public record Group(String title, List<ProgressViews.Entry> entries) {

		public long unlockedCount() {
			return entries.stream().filter(ProgressViews.Entry::unlocked).count();
		}
	}

	@GetMapping("/runs")
	public String runs(@CurrentPlayer String playerId, Model model) {
		List<RunView> history = game.history(playerId);
		model.addAttribute("runs", history);
		model.addAttribute("career", new Career(
				history.size(),
				(int) history.stream().filter(r -> "WON".equals(r.status())).count(),
				history.stream().map(RunView::peakWorth).max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO),
				history.stream().mapToInt(RunView::upgrades).sum(),
				history.stream().mapToInt(RunView::wins).sum()));
		return "runs";
	}

	@PostMapping("/start/roguelike")
	public String startRoguelike(@CurrentPlayer String playerId, @RequestParam String difficulty,
			@RequestParam long goal, @RequestParam(defaultValue = "/play") String next,
			@RequestParam(name = "game", defaultValue = "cs2") String gameCode, RedirectAttributes redirect) {
		SteamGame steamGame = SteamGame.fromCode(gameCode);
		try {
			game.startRoguelike(playerId, steamGame, difficulty, BigDecimal.valueOf(goal));
			return "redirect:" + safeNext(next);
		}
		catch (GameException e) {
			redirect.addFlashAttribute("error", e.getMessage());
			return "redirect:/?game=" + steamGame.code();
		}
	}

	@PostMapping("/start/steam")
	public String startSteam(@CurrentPlayer String playerId, @RequestParam(required = false) String steamRef,
			@RequestParam(required = false) List<MultipartFile> inventoryFile, @RequestParam BigDecimal multiplier,
			@RequestParam(name = "game", defaultValue = "cs2") String gameCode, RedirectAttributes redirect) {
		SteamGame steamGame = SteamGame.fromCode(gameCode);
		try {
			// Файл, сохранённый игроком из браузера, важнее ссылки: это запасной путь на случай,
			// когда Steam не отвечает на автоматические запросы
			List<byte[]> pages = readUploads(inventoryFile);
			// Сеть — до транзакции: пока Steam думает, база не заблокирована
			SteamInventory inventory = pages.isEmpty() ? steam.fetch(steamRef, steamGame)
					: steam.parse(pages, steamGame);
			game.startSteam(playerId, inventory, multiplier);
			return "redirect:/play";
		}
		catch (SteamImportException | GameException e) {
			redirect.addFlashAttribute("steamError", e.getMessage());
			redirect.addFlashAttribute("steamRef", steamRef);
			return "redirect:/?game=" + steamGame.code();
		}
	}

	@PostMapping("/abandon")
	public String abandon(@CurrentPlayer String playerId) {
		game.abandon(playerId);
		return "redirect:/";
	}

	/** Игровая вкладка: сама игра, если забег идёт, иначе — заглушка с быстрым стартом. */
	private String gamePage(String playerId, String section, Model model) {
		Optional<RunView> run = game.overview(playerId);
		if (run.filter(RunView::active).isPresent()) {
			// Витрина, фильтры и лента цен — той игры, предметами которой идёт забег
			model.addAttribute("game", SteamGame.fromCode(run.get().game()));
			return section;
		}
		String[] copy = NO_RUN_COPY.get(section);
		model.addAttribute("section", section);
		model.addAttribute("sectionTitle", copy[0]);
		model.addAttribute("sectionLead", copy[1]);
		model.addAttribute("lastRun", run.orElse(null));
		addStartOptions(model);
		return "norun";
	}

	private void addStartOptions(Model model) {
		model.addAttribute("difficulties", game.difficulties());
		List<Long> goals = game.goals().stream().map(BigDecimal::longValue).toList();
		model.addAttribute("goals", goals);
		// Цель для быстрого старта: бюджет ×10, а если такой нет — ближайшая побольше бюджета
		Map<String, Long> quickGoals = new java.util.HashMap<>();
		for (var difficulty : game.difficulties()) {
			long budget = difficulty.startBudget().longValue();
			long goal = goals.contains(budget * 10) ? budget * 10
					: goals.stream().filter(g -> g > budget).findFirst().orElse(goals.get(goals.size() - 1));
			quickGoals.put(difficulty.id(), goal);
		}
		model.addAttribute("quickGoals", quickGoals);
	}

	/** После старта забега возвращаем на ту вкладку, откуда начали; только на свои страницы. */
	private static String safeNext(String next) {
		return List.of("/play", "/crash", "/shop").contains(next) ? next : "/play";
	}

	private static List<byte[]> readUploads(List<MultipartFile> files) {
		List<byte[]> pages = new ArrayList<>();
		if (files == null) {
			return pages;
		}
		for (MultipartFile file : files) {
			if (file.isEmpty()) {
				continue; // браузер шлёт пустую часть, если файл не выбран
			}
			try {
				pages.add(file.getBytes());
			}
			catch (IOException e) {
				throw new SteamImportException("Не удалось прочитать загруженный файл");
			}
		}
		return pages;
	}
}
