package dev.fantik.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;

import dev.fantik.account.AccountService.SignedIn;
import dev.fantik.game.GameService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
		"fantik.market.auto-refresh=false",
		"fantik.market.cache-dir=src/test/resources/market-cache",
		"spring.datasource.url=jdbc:h2:mem:account-test;DB_CLOSE_DELAY=-1" })
class AccountServiceTest {

	@Autowired
	private AccountService accounts;

	@Autowired
	private GameService game;

	@Autowired
	private AccountRepository repository;

	private static String guest() {
		return UUID.randomUUID().toString();
	}

	/** Уникальный ник для каждого теста: база общая на весь класс. */
	private static String nick() {
		return "p" + UUID.randomUUID().toString().substring(0, 8);
	}

	@Test
	void registrationKeepsTheGuestProgressAndAnotherBrowserSeesIt() {
		String guest = guest();
		game.startRoguelike(guest, "tourist", new BigDecimal("10000"));
		String name = nick();

		SignedIn registered = accounts.register(guest, name, "secret1", "secret1", "10.0.0.1");

		assertThat(registered.account().playerId()).isEqualTo(guest);
		assertThat(accounts.isClaimed(guest)).isTrue();
		// «Другой браузер»: вход по нику в другом регистре открывает тот же забег
		SignedIn elsewhere = accounts.login(name.toUpperCase(), "secret1", "10.0.0.2");
		assertThat(elsewhere.token()).isNotEqualTo(registered.token());
		assertThat(accounts.bySession(elsewhere.token())).get()
				.satisfies(account -> assertThat(account.playerId()).isEqualTo(guest));
		assertThat(game.state(guest)).isPresent();
	}

	@Test
	void passwordIsStoredOnlyAsAHash() {
		String name = nick();
		accounts.register(guest(), name, "hunter22", "hunter22", "10.0.1.1");

		Account stored = repository.findByLoginKey(name).orElseThrow();

		assertThat(stored.getPasswordHash()).startsWith("$2").doesNotContain("hunter22");
	}

	@Test
	void takenNicknameIsRejectedRegardlessOfCase() {
		String name = nick();
		accounts.register(guest(), name, "secret1", "secret1", "10.0.2.1");

		assertThatThrownBy(() -> accounts.register(guest(), name.toUpperCase(), "secret1", "secret1", "10.0.2.1"))
				.isInstanceOf(AccountException.class)
				.hasMessageContaining("уже занят");
	}

	@Test
	void badInputIsExplained() {
		assertThatThrownBy(() -> accounts.register(guest(), "ab", "secret1", "secret1", "10.0.3.1"))
				.hasMessageContaining("от 3 до 20");
		assertThatThrownBy(() -> accounts.register(guest(), "has space", "secret1", "secret1", "10.0.3.1"))
				.hasMessageContaining("от 3 до 20");
		assertThatThrownBy(() -> accounts.register(guest(), nick(), "12345", "12345", "10.0.3.1"))
				.hasMessageContaining("минимум 6");
		assertThatThrownBy(() -> accounts.register(guest(), nick(), "secret1", "secret2", "10.0.3.1"))
				.hasMessageContaining("не совпадают");
		// Кириллический ник — можно
		assertThat(accounts.register(guest(), "Игрок_" + nick().substring(1, 6), "секрет1", "секрет1", "10.0.3.1")
				.account().username()).startsWith("Игрок_");
	}

	@Test
	void wrongPasswordAndUnknownNicknameLookTheSame() {
		String name = nick();
		accounts.register(guest(), name, "secret1", "secret1", "10.0.4.1");

		assertThatThrownBy(() -> accounts.login(name, "wrong-password", "10.0.4.2"))
				.hasMessage("Неверный ник или пароль");
		assertThatThrownBy(() -> accounts.login(nick(), "secret1", "10.0.4.2"))
				.hasMessage("Неверный ник или пароль");
	}

	@Test
	void guessingIsThrottledEvenWithTheRightPasswordAfterwards() {
		String name = nick();
		accounts.register(guest(), name, "secret1", "secret1", "10.0.5.1");

		for (int i = 0; i < 8; i++) {
			assertThatThrownBy(() -> accounts.login(name, "guess", "10.0.5.2")).hasMessage("Неверный ник или пароль");
		}

		assertThatThrownBy(() -> accounts.login(name, "secret1", "10.0.5.3"))
				.hasMessageContaining("Слишком много");
	}

	@Test
	void logoutClosesOnlyThatSession() {
		String name = nick();
		SignedIn first = accounts.register(guest(), name, "secret1", "secret1", "10.0.6.1");
		SignedIn second = accounts.login(name, "secret1", "10.0.6.1");

		accounts.logout(first.token());

		assertThat(accounts.bySession(first.token())).isEmpty();
		assertThat(accounts.bySession(second.token())).isPresent();
		assertThat(accounts.bySession("not-a-token")).isEmpty();
	}
}
