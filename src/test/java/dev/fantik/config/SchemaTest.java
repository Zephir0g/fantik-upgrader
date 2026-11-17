package dev.fantik.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Схема, которую Hibernate создаёт на пустой базе, не должна содержать ни нативных ENUM-колонок,
 * ни CHECK-ограничений.
 *
 * <p>Обе вещи появляются сами собой, стоит завести в сущности поле-перечисление, и обе ломают игру
 * не сразу: ENUM — когда в перечисление добавят значение, CHECK в H2 — через полчаса после создания
 * таблицы, когда пул закроет создавшее её соединение (вставка падает с "database has been closed").
 * Обычные тесты этого не видят, поэтому проверяем саму схему.
 */
@SpringBootTest(properties = {
		"fantik.market.auto-refresh=false",
		"fantik.market.cache-dir=src/test/resources/market-cache",
		"spring.datasource.url=jdbc:h2:mem:schema-test;DB_CLOSE_DELAY=-1" })
class SchemaTest {

	@Autowired
	private SchemaPatch schemaPatch;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void freshSchemaHasNoCheckConstraintsAndNoEnumColumns() {
		// Таблицы на месте — значит, проверка ниже смотрит не в пустоту
		assertThat(jdbc.queryForList("""
				SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC'
				""", String.class)).contains("GAME_RUN", "INVENTORY_ITEM", "CRASH_ROUND", "UPGRADE_RECORD");

		// Патч отработал при старте и ничего не нашёл: Hibernate сам создал схему без изъянов
		assertThat(schemaPatch.fixesApplied()).isZero();
		assertThat(schemaPatch.checkConstraints()).isEmpty();
		assertThat(schemaPatch.enumColumns()).isEmpty();
	}

	@Test
	void statusColumnsArePlainStrings() {
		assertThat(jdbc.queryForList("""
				SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS
				WHERE TABLE_SCHEMA = 'PUBLIC'
				  AND COLUMN_NAME IN ('RUN_STATUS', 'GAME_MODE', 'ORIGIN', 'ROUND_STATUS')
				""", String.class)).hasSize(4).containsOnly("CHARACTER VARYING");
	}
}
