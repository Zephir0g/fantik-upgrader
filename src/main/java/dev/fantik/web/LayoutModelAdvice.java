package dev.fantik.web;

import dev.fantik.account.AccountService.AccountView;
import dev.fantik.progress.AchievementService;
import dev.fantik.progress.ProgressViews;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Данные для шапки каждой HTML-страницы: уровень игрока и аккаунт. Только для страничных
 * контроллеров — JSON API и проверка здоровья их не считают.
 */
@ControllerAdvice(assignableTypes = { PageController.class, AccountController.class })
public class LayoutModelAdvice {

	private final AchievementService achievements;
	private final PlayerIdentity identity;

	public LayoutModelAdvice(AchievementService achievements, PlayerIdentity identity) {
		this.achievements = achievements;
		this.identity = identity;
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
