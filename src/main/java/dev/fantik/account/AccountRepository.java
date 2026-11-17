package dev.fantik.account;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, Long> {

	Optional<Account> findByLoginKey(String loginKey);

	boolean existsByLoginKey(String loginKey);

	boolean existsByPlayerId(String playerId);
}
