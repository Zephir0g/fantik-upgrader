package dev.fantik.progress;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PlayerAchievementRepository extends JpaRepository<PlayerAchievement, Long> {

	boolean existsByPlayerIdAndCode(String playerId, String code);

	List<PlayerAchievement> findByPlayerIdOrderByUnlockedAtAsc(String playerId);

	List<PlayerAchievement> findByPlayerIdAndNotifiedFalseOrderByIdAsc(String playerId);

	long countByPlayerId(String playerId);
}
