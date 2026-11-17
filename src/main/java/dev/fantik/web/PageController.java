package dev.fantik.web;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import dev.fantik.game.GameException;
import dev.fantik.game.GameService;
import dev.fantik.game.dto.GameStateView;
import dev.fantik.game.dto.RunView;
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

/** Страницы на Thymeleaf: старт, апгрейдер, история забегов. */
@Controller
public class PageController {

	/** Сводка по всем забегам игрока для шапки истории. */
	public record Career(int runs, int won, BigDecimal bestPeak, int upgrades, int upgradesWon) {
	}

	private final GameService game;
	private final SteamInventoryClient steam;

	public PageController(GameService game, SteamInventoryClient steam) {
		this.game = game;
		this.steam = steam;
	}

	@GetMapping("/")
	public String index(@CurrentPlayer String playerId, Model model) {
		Optional<RunView> current = game.state(playerId).map(GameStateView::run);
		model.addAttribute("activeRun", current.filter(RunView::active).orElse(null));
		model.addAttribute("difficulties", game.difficulties());
		model.addAttribute("goals", game.goals().stream().map(BigDecimal::longValue).toList());
		model.addAttribute("steamMultipliers",
				game.steamGoalMultipliers().stream().map(m -> m.stripTrailingZeros().toPlainString()).toList());
		model.addAttribute("steamEdgePercent",
				game.steamHouseEdge().multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString());
		return "index";
	}

	@GetMapping("/play")
	public String play(@CurrentPlayer String playerId) {
		// Страницу наполняет JS через /api/game/state; сюда нельзя, пока не начат хотя бы один забег
		return game.state(playerId).isPresent() ? "play" : "redirect:/";
	}

	@GetMapping("/crash")
	public String crash(@CurrentPlayer String playerId) {
		return game.state(playerId).isPresent() ? "crash" : "redirect:/";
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
			@RequestParam long goal, RedirectAttributes redirect) {
		try {
			game.startRoguelike(playerId, difficulty, BigDecimal.valueOf(goal));
			return "redirect:/play";
		}
		catch (GameException e) {
			redirect.addFlashAttribute("error", e.getMessage());
			return "redirect:/";
		}
	}

	@PostMapping("/start/steam")
	public String startSteam(@CurrentPlayer String playerId, @RequestParam(required = false) String steamRef,
			@RequestParam(required = false) List<MultipartFile> inventoryFile, @RequestParam BigDecimal multiplier,
			RedirectAttributes redirect) {
		try {
			// Файл, сохранённый игроком из браузера, важнее ссылки: это запасной путь на случай,
			// когда Steam не отвечает на автоматические запросы
			List<byte[]> pages = readUploads(inventoryFile);
			// Сеть — до транзакции: пока Steam думает, база не заблокирована
			SteamInventory inventory = pages.isEmpty() ? steam.fetch(steamRef) : steam.parse(pages);
			game.startSteam(playerId, inventory, multiplier);
			return "redirect:/play";
		}
		catch (SteamImportException | GameException e) {
			redirect.addFlashAttribute("steamError", e.getMessage());
			redirect.addFlashAttribute("steamRef", steamRef);
			return "redirect:/";
		}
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

	@PostMapping("/abandon")
	public String abandon(@CurrentPlayer String playerId) {
		game.abandon(playerId);
		return "redirect:/";
	}
}
