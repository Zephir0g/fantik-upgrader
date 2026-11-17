package dev.fantik.web;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import dev.fantik.account.AccountService;
import dev.fantik.account.AccountService.AccountView;
import dev.fantik.account.AccountService.SignedIn;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Кто сейчас играет. Порядок такой:
 * <ol>
 * <li>есть действующий вход в аккаунт (cookie {@value #SESSION_COOKIE}) — прогресс аккаунта;</li>
 * <li>иначе гость: случайный UUID в cookie {@value #PLAYER_COOKIE}. Если этот прогресс уже забрал
 * себе аккаунт (игрок зарегистрировался, а потом вышел), гостю выдаётся новый — чужой прогресс без
 * пароля не открывается.</li>
 * </ol>
 * Сам визит ничего не пишет в базу, поэтому поисковые роботы и проверки хостинга её не засоряют.
 */
@Component
public class PlayerIdentity {

	static final String PLAYER_COOKIE = "FANTIK_PLAYER";
	static final String SESSION_COOKIE = "FANTIK_SESSION";
	private static final Duration GUEST_TTL = Duration.ofDays(365);
	/** В одном запросе игрок нужен несколько раз (шапка, обработчик): определяем его один раз. */
	private static final String RESOLVED = PlayerIdentity.class.getName() + ".resolved";

	/** Игрок и, если выполнен вход, его аккаунт. */
	public record Identity(String playerId, AccountView account) {

		public boolean signedIn() {
			return account != null;
		}
	}

	private final AccountService accounts;

	public PlayerIdentity(AccountService accounts) {
		this.accounts = accounts;
	}

	public Identity identify(HttpServletRequest request, HttpServletResponse response) {
		if (request.getAttribute(RESOLVED) instanceof Identity known) {
			return known;
		}
		Identity identity = resolve(request, response);
		request.setAttribute(RESOLVED, identity);
		return identity;
	}

	/** Вход выполнен: запоминаем его в cookie, и уже этот запрос видит игрока аккаунта. */
	public void signIn(HttpServletRequest request, HttpServletResponse response, SignedIn signedIn) {
		writeCookie(request, response, SESSION_COOKIE, signedIn.token(), AccountService.SESSION_TTL);
		request.setAttribute(RESOLVED, new Identity(signedIn.account().playerId(), signedIn.account()));
	}

	/** Выход: вход на этом браузере закрывается; гостевой прогресс, если был, возвращается. */
	public void signOut(HttpServletRequest request, HttpServletResponse response) {
		readCookie(request, SESSION_COOKIE).ifPresent(accounts::logout);
		writeCookie(request, response, SESSION_COOKIE, "", Duration.ZERO);
		request.removeAttribute(RESOLVED);
	}

	private Identity resolve(HttpServletRequest request, HttpServletResponse response) {
		Optional<String> token = readCookie(request, SESSION_COOKIE);
		if (token.isPresent()) {
			Optional<AccountView> account = accounts.bySession(token.get());
			if (account.isPresent()) {
				return new Identity(account.get().playerId(), account.get());
			}
			// Вход просрочен или закрыт с другого места — забываем его
			writeCookie(request, response, SESSION_COOKIE, "", Duration.ZERO);
		}
		Optional<String> guest = readCookie(request, PLAYER_COOKIE).flatMap(PlayerIdentity::uuid);
		if (guest.isPresent() && !accounts.isClaimed(guest.get())) {
			return new Identity(guest.get(), null);
		}
		String created = UUID.randomUUID().toString();
		writeCookie(request, response, PLAYER_COOKIE, created, GUEST_TTL);
		return new Identity(created, null);
	}

	private static Optional<String> readCookie(HttpServletRequest request, String name) {
		if (request.getCookies() == null) {
			return Optional.empty();
		}
		for (Cookie cookie : request.getCookies()) {
			if (name.equals(cookie.getName()) && !cookie.getValue().isEmpty()) {
				return Optional.of(cookie.getValue());
			}
		}
		return Optional.empty();
	}

	/** Идентификатор гостя, если он похож на настоящий UUID (чужую строку в базу не пускаем). */
	private static Optional<String> uuid(String value) {
		try {
			return Optional.of(UUID.fromString(value).toString());
		}
		catch (IllegalArgumentException e) {
			return Optional.empty();
		}
	}

	private static void writeCookie(HttpServletRequest request, HttpServletResponse response, String name,
			String value, Duration maxAge) {
		if (response == null) {
			return;
		}
		response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(name, value)
				.path("/")
				.httpOnly(true)
				.secure(request.isSecure())
				.sameSite("Lax")
				.maxAge(maxAge)
				.build()
				.toString());
	}
}
