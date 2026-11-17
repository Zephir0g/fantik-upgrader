package dev.fantik.game.repo;

import java.util.List;
import java.util.Optional;

import dev.fantik.game.model.GameRun;
import dev.fantik.game.model.RunStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GameRunRepository extends JpaRepository<GameRun, Long> {

	/**
	 * Забеги игрока в заданном статусе с блокировкой строк до конца транзакции: два одновременных
	 * запроса (двойной клик по "Апгрейд", вторая вкладка) не смогут потратить одну ставку дважды.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from GameRun r where r.playerId = :playerId and r.status = :status order by r.id desc")
	List<GameRun> lockByPlayerAndStatusName(@Param("playerId") String playerId, @Param("status") String status);

	default List<GameRun> lockByPlayerAndStatus(String playerId, RunStatus status) {
		return lockByPlayerAndStatusName(playerId, status.name());
	}

	Optional<GameRun> findFirstByPlayerIdOrderByIdDesc(String playerId);

	List<GameRun> findTop50ByPlayerIdOrderByIdDesc(String playerId);

	/** Играл ли игрок в другую игру; у старых забегов игра не записана — это CS2. */
	@Query("select count(r) from GameRun r where r.playerId = :playerId and coalesce(r.steamGame, 'cs2') <> :game")
	long countOtherGameRuns(@Param("playerId") String playerId, @Param("game") String gameCode);

	default boolean playedOtherGame(String playerId, String gameCode) {
		return countOtherGameRuns(playerId, gameCode) > 0;
	}
}
