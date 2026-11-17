package dev.fantik.config;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Починка баз, созданных ранними версиями, где режим, статус и происхождение предмета были
 * полями-перечислениями. Hibernate тогда завёл под них:
 * <ul>
 * <li>нативные ENUM-колонки — в них нельзя записать значение, появившееся позже ("куплен с баланса");</li>
 * <li>CHECK-ограничения со списком значений — в H2 они начинают падать с "database has been closed",
 * как только пул закроет соединение, которым создавалась таблица.</li>
 * </ul>
 * Сейчас эти поля — обычные строки, так что на новой базе делать нечего. Своих CHECK-ограничений
 * у приложения нет, поэтому удаляются все найденные.
 */
@Component
public class SchemaPatch implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(SchemaPatch.class);

	private final DataSource dataSource;
	private final JdbcTemplate jdbc;
	private int fixesApplied;

	public SchemaPatch(DataSource dataSource, JdbcTemplate jdbc) {
		this.dataSource = dataSource;
		this.jdbc = jdbc;
	}

	@Override
	public void run(ApplicationArguments args) throws SQLException {
		try (Connection connection = dataSource.getConnection()) {
			String product = connection.getMetaData().getDatabaseProductName();
			log.info("Database: {} {}", product, connection.getMetaData().getDatabaseProductVersion());
			if (!"H2".equalsIgnoreCase(product)) {
				return; // PostgreSQL заводится текущей версией с нуля, чинить нечего
			}
		}
		for (Map<String, Object> constraint : checkConstraints()) {
			String table = (String) constraint.get("TABLE_NAME");
			String name = (String) constraint.get("CONSTRAINT_NAME");
			jdbc.execute("ALTER TABLE \"" + table + "\" DROP CONSTRAINT \"" + name + "\"");
			log.info("Schema patch: dropped CHECK constraint {} on {}", name, table);
			fixesApplied++;
		}
		for (Map<String, Object> column : enumColumns()) {
			String table = (String) column.get("TABLE_NAME");
			String name = (String) column.get("COLUMN_NAME");
			jdbc.execute("ALTER TABLE \"" + table + "\" ALTER COLUMN \"" + name + "\" SET DATA TYPE VARCHAR(32)");
			log.info("Schema patch: {}.{} converted from ENUM to VARCHAR", table, name);
			fixesApplied++;
		}
	}

	/** Сколько изъянов схемы исправлено при этом запуске; на базе, созданной текущей версией, — ноль. */
	public int fixesApplied() {
		return fixesApplied;
	}

	public List<Map<String, Object>> checkConstraints() {
		return jdbc.queryForList("""
				SELECT TABLE_NAME, CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS
				WHERE TABLE_SCHEMA = 'PUBLIC' AND CONSTRAINT_TYPE = 'CHECK'
				""");
	}

	public List<Map<String, Object>> enumColumns() {
		return jdbc.queryForList("""
				SELECT TABLE_NAME, COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS
				WHERE TABLE_SCHEMA = 'PUBLIC' AND DATA_TYPE = 'ENUM'
				""");
	}
}
