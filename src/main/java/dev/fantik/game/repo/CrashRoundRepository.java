package dev.fantik.game.repo;

import java.util.List;
import java.util.Optional;

import dev.fantik.game.model.CrashRound;
import dev.fantik.game.model.CrashStatus;
import org.springframework.data.jpa.repository.JpaRepository;

/** Статус раунда в базе — строка (см. {@link dev.fantik.game.model.GameRun}), поэтому запросы принимают имя статуса. */
public interface CrashRoundRepository extends JpaRepository<CrashRound, Long> {

	Optional<CrashRound> findFirstByRunIdAndStatusOrderByIdDesc(Long runId, String status);

	Optional<CrashRound> findFirstByRunIdOrderByIdDesc(Long runId);

	List<CrashRound> findTop20ByRunIdAndStatusNotOrderByIdDesc(Long runId, String status);

	default Optional<CrashRound> findFlying(Long runId) {
		return findFirstByRunIdAndStatusOrderByIdDesc(runId, CrashStatus.FLYING.name());
	}

	default List<CrashRound> findRecentFinished(Long runId) {
		return findTop20ByRunIdAndStatusNotOrderByIdDesc(runId, CrashStatus.FLYING.name());
	}
}
