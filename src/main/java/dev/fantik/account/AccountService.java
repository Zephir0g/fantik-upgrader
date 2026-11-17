package dev.fantik.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Короткая аутентификация: ник и пароль, без почты. Регистрация забирает в аккаунт текущий гостевой
 * прогресс, вход на другом браузере открывает тот же прогресс. Пароли хранятся только как BCrypt-хэш.
 */
@Service
public class AccountService {

	/** Сколько живёт вход на одном браузере. */
	public static final Duration SESSION_TTL = Duration.ofDays(180);

	/** Латиница, кириллица, цифры, «_», «-», «.»; 3–20 символов. */
	private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_.\\-А-Яа-яЁё]{3,20}");
	private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
	private static final int MIN_PASSWORD = 6;
	/** BCrypt учитывает только первые 72 байта пароля. */
	private static final int MAX_PASSWORD_BYTES = 72;

	public record AccountView(String username, String playerId, Instant createdAt) {

		private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneOffset.UTC);

		/** Дата регистрации для страницы аккаунта. */
		public String since() {
			return DATE.format(createdAt);
		}
	}

	public record SignedIn(String token, AccountView account) {
	}

	private final AccountRepository accounts;
	private final PlayerSessionRepository sessions;
	private final Clock clock;
	private final PasswordEncoder encoder = new BCryptPasswordEncoder();
	private final SecureRandom random = new SecureRandom();
	/** Хэш-пустышка: проверка несуществующего ника занимает столько же времени, сколько настоящего. */
	private final String dummyHash = encoder.encode("fantik-no-such-account");
	/** Неудачные входы: на ник и на адрес. */
	private final Throttle failures = new Throttle(8, Duration.ofMinutes(15));
	private final Throttle failuresByAddress = new Throttle(30, Duration.ofMinutes(15));
	private final Throttle registrations = new Throttle(10, Duration.ofHours(1));

	public AccountService(AccountRepository accounts, PlayerSessionRepository sessions, Clock clock) {
		this.accounts = accounts;
		this.sessions = sessions;
		this.clock = clock;
	}

	/** Новый аккаунт; гостевой прогресс {@code playerId} становится его прогрессом. */
	@Transactional
	public SignedIn register(String playerId, String username, String password, String repeat, String address) {
		String name = username == null ? "" : username.strip();
		if (!USERNAME.matcher(name).matches()) {
			throw new AccountException("Ник — от 3 до 20 символов: буквы, цифры, «_», «-» или «.»");
		}
		checkPassword(password);
		if (!password.equals(repeat)) {
			throw new AccountException("Пароли не совпадают");
		}
		Instant now = clock.instant();
		if (!registrations.allowed(address, now)) {
			throw new AccountException("С этого адреса только что завели много аккаунтов. Попробуй через час.");
		}
		String key = name.toLowerCase(Locale.ROOT);
		if (accounts.existsByLoginKey(key)) {
			throw new AccountException("Ник «" + name + "» уже занят");
		}
		if (accounts.existsByPlayerId(playerId)) {
			throw new AccountException("Этот прогресс уже сохранён в аккаунте — просто войди");
		}
		Account account;
		try {
			account = accounts.saveAndFlush(new Account(name, key, encoder.encode(password), playerId, now));
		}
		catch (DataIntegrityViolationException e) {
			// Кто-то занял ник в ту же секунду
			throw new AccountException("Ник «" + name + "» уже занят");
		}
		registrations.hit(address, now);
		return openSession(account, now);
	}

	@Transactional
	public SignedIn login(String username, String password, String address) {
		String key = username == null ? "" : username.strip().toLowerCase(Locale.ROOT);
		Instant now = clock.instant();
		if (!failures.allowed(key, now) || !failuresByAddress.allowed(address, now)) {
			throw new AccountException("Слишком много неудачных попыток. Попробуй минут через 15.");
		}
		Optional<Account> account = USERNAME.matcher(key).matches() ? accounts.findByLoginKey(key) : Optional.empty();
		String candidate = password == null ? "" : password;
		boolean fits = candidate.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES;
		boolean matches = fits && account.isPresent() && encoder.matches(candidate, account.get().getPasswordHash());
		if (!matches) {
			if (account.isEmpty() && fits) {
				encoder.matches(candidate, dummyHash);
			}
			failures.hit(key, now);
			failuresByAddress.hit(address, now);
			throw new AccountException("Неверный ник или пароль");
		}
		failures.reset(key);
		return openSession(account.get(), now);
	}

	/** Аккаунт, в который выполнен вход с этим токеном. */
	@Transactional(readOnly = true)
	public Optional<AccountView> bySession(String token) {
		if (token == null || !TOKEN.matcher(token).matches()) {
			return Optional.empty();
		}
		Instant now = clock.instant();
		return sessions.findById(sha256(token))
				.filter(session -> session.getExpiresAt().isAfter(now))
				.flatMap(session -> accounts.findById(session.getAccountId()))
				.map(AccountService::view);
	}

	@Transactional
	public void logout(String token) {
		if (token != null && TOKEN.matcher(token).matches()) {
			sessions.deleteById(sha256(token));
		}
	}

	/** Принадлежит ли гостевой прогресс аккаунту: тогда без входа он недоступен. */
	@Transactional(readOnly = true)
	public boolean isClaimed(String playerId) {
		return accounts.existsByPlayerId(playerId);
	}

	private SignedIn openSession(Account account, Instant now) {
		byte[] raw = new byte[32];
		random.nextBytes(raw);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
		sessions.save(new PlayerSession(sha256(token), account.getId(), now, now.plus(SESSION_TTL)));
		// Изредка подчищаем просроченные входы, отдельный планировщик ради этого не нужен
		if (random.nextInt(50) == 0) {
			sessions.deleteExpired(now);
		}
		return new SignedIn(token, view(account));
	}

	private static void checkPassword(String password) {
		if (password == null || password.length() < MIN_PASSWORD) {
			throw new AccountException("Пароль — минимум " + MIN_PASSWORD + " символов");
		}
		if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
			throw new AccountException("Пароль слишком длинный: до 72 латинских или 36 русских букв");
		}
	}

	private static AccountView view(Account account) {
		return new AccountView(account.getUsername(), account.getPlayerId(), account.getCreatedAt());
	}

	private static String sha256(String value) {
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
