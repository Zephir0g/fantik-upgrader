package dev.fantik.web;

import dev.fantik.account.AccountService.AccountView;
import dev.fantik.game.GameService;
import dev.fantik.market.SteamGame;
import dev.fantik.progress.AchievementService;
import dev.fantik.progress.ProgressViews;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Данные для шапки каждой HTML-страницы: уровень игрока, аккаунт и игра (CS2 или Dota 2), под которую
 * оформлена страница. Только для страничных контроллеров — JSON API и проверка здоровья их не считают.
 */
@ControllerAdvice(assignableTypes = { PageController.class, AccountController.class })
public class LayoutModelAdvice {

	private final AchievementService achievements;
	private final PlayerIdentity identity;
	private final GameService games;

	public LayoutModelAdvice(AchievementService achievements, PlayerIdentity identity, GameService games) {
		this.achievements = achievements;
		this.identity = identity;
		this.games = games;
	}

	/**
	 * Игра страницы: выбранная переключателем ({@code ?game=}), иначе игра последнего забега. Страницы
	 * идущего забега подменяют её игрой самого забега.
	 */
	@ModelAttribute("game")
	public SteamGame game(@CurrentPlayer String playerId, @RequestParam(name = "game", required = false) String requested) {
		return requested != null && !requested.isBlank() ? SteamGame.fromCode(requested) : games.lastGame(playerId);
	}

	@ModelAttribute("games")
	public SteamGame[] games() {
		return SteamGame.values();
	}

	@ModelAttribute("profile")
	public ProgressViews.Profile profile(@CurrentPlayer String playerId) {
		return achievements.profileView(playerId);
	}

	/** Аккаунт, в который выполнен вход; {@code null} — играет гость. */
	@ModelAttribute("account")
	public AccountView account(HttpServletRequest request, HttpServletResponse response) {
		return identity.identify(request, response).account();
	}
}
