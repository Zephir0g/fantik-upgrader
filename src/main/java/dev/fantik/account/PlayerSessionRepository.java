package dev.fantik.account;

import java.time.Instant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PlayerSessionRepository extends JpaRepository<PlayerSession, String> {

	@Modifying
	@Query("delete from PlayerSession s where s.expiresAt < :now")
	int deleteExpired(@Param("now") Instant now);
}
