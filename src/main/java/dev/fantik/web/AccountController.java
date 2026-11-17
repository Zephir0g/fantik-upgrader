package dev.fantik.web;

import java.net.URI;

import dev.fantik.account.AccountException;
import dev.fantik.account.AccountService;
import dev.fantik.account.AccountService.SignedIn;
import dev.fantik.game.GameService;
import dev.fantik.web.PlayerIdentity.Identity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Страница аккаунта: регистрация, вход и выход. */
@Controller
public class AccountController {

	private final AccountService accounts;
	private final PlayerIdentity identity;
	private final GameService game;

	public AccountController(AccountService accounts, PlayerIdentity identity, GameService game) {
		this.accounts = accounts;
		this.identity = identity;
		this.game = game;
	}

	@GetMapping("/account")
	public String page(HttpServletRequest request, HttpServletResponse response, Model model) {
		Identity who = identity.identify(request, response);
		if (who.signedIn()) {
			model.addAttribute("runCount", game.history(who.playerId()).size());
		}
		return "account";
	}

	@GetMapping("/login")
	public String login() {
		return "redirect:/account";
	}

	@PostMapping("/account/register")
	public String register(@RequestParam(defaultValue = "") String username,
			@RequestParam(defaultValue = "") String password, @RequestParam(defaultValue = "") String repeat,
			HttpServletRequest request, HttpServletResponse response, RedirectAttributes redirect) {
		requireSameSite(request);
		Identity who = identity.identify(request, response);
		if (who.signedIn()) {
			redirect.addFlashAttribute("notice", "Ты уже вошёл как «" + who.account().username() + "»");
			return "redirect:/account";
		}
		try {
			SignedIn signedIn = accounts.register(who.playerId(), username, password, repeat, request.getRemoteAddr());
			identity.signIn(request, response, signedIn);
			redirect.addFlashAttribute("notice",
					"Аккаунт «" + signedIn.account().username() + "» создан — прогресс сохранён за ним.");
			return "redirect:/account";
		}
		catch (AccountException e) {
			redirect.addFlashAttribute("registerError", e.getMessage());
			redirect.addFlashAttribute("registerName", username);
			return "redirect:/account#register";
		}
	}

	@PostMapping("/account/login")
	public String signIn(@RequestParam(defaultValue = "") String username,
			@RequestParam(defaultValue = "") String password, HttpServletRequest request, HttpServletResponse response,
			RedirectAttributes redirect) {
		requireSameSite(request);
		try {
			SignedIn signedIn = accounts.login(username, password, request.getRemoteAddr());
			identity.signIn(request, response, signedIn);
			redirect.addFlashAttribute("notice", "С возвращением, " + signedIn.account().username() + "!");
			return "redirect:/";
		}
		catch (AccountException e) {
			redirect.addFlashAttribute("loginError", e.getMessage());
			redirect.addFlashAttribute("loginName", username);
			return "redirect:/account";
		}
	}

	@PostMapping("/account/logout")
	public String signOut(HttpServletRequest request, HttpServletResponse response) {
		requireSameSite(request);
		identity.signOut(request, response);
		return "redirect:/";
	}

	/**
	 * Формы входа принимаются только со страниц самого сайта. Cookie уже помечены SameSite=Lax;
	 * эта проверка дополнительно не даёт чужой странице залогинить посетителя в свой аккаунт.
	 */
	private static void requireSameSite(HttpServletRequest request) {
		String origin = request.getHeader("Origin");
		if (origin == null) {
			return; // старые браузеры и не-браузерные клиенты Origin не шлют
		}
		try {
			String host = URI.create(origin).getHost();
			if (host != null && host.equalsIgnoreCase(request.getServerName())) {
				return;
			}
		}
		catch (IllegalArgumentException e) {
			// ниже — отказ
		}
		throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Форма отправлена с чужого сайта");
	}
}
