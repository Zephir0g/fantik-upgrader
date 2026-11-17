package dev.fantik.game.repo;

import java.util.Collection;
import java.util.List;

import dev.fantik.game.model.InventoryItem;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InventoryItemRepository extends JpaRepository<InventoryItem, Long> {

	List<InventoryItem> findByRunId(Long runId);

	List<InventoryItem> findByRunIdAndIdIn(Long runId, Collection<Long> ids);

	long countByRunId(Long runId);
}
