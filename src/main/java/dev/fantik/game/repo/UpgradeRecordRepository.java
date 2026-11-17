package dev.fantik.game.repo;

import java.util.List;

import dev.fantik.game.model.UpgradeRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UpgradeRecordRepository extends JpaRepository<UpgradeRecord, Long> {

	List<UpgradeRecord> findTop30ByRunIdOrderByIdDesc(Long runId);
}
