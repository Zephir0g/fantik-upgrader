package dev.fantik.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

class DatabaseUrlTest {

	@Test
	void neonConnectionStringBecomesJdbcSettings() {
		Map<String, String> properties = DatabaseUrl.toSpringProperties(
				"postgresql://neondb_owner:npg_AbC123@ep-cool-name-a1b2c3.eu-central-1.aws.neon.tech/neondb"
						+ "?sslmode=require&channel_binding=require");

		assertThat(properties)
				.containsEntry("spring.datasource.url",
						"jdbc:postgresql://ep-cool-name-a1b2c3.eu-central-1.aws.neon.tech/neondb?sslmode=require")
				.containsEntry("spring.datasource.username", "neondb_owner")
				.containsEntry("spring.datasource.password", "npg_AbC123")
				.containsEntry("spring.datasource.hikari.minimum-idle", "0");
	}

	@Test
	void renderStyleUrlWithPortAndEncodedPasswordIsDecoded() {
		Map<String, String> properties = DatabaseUrl
				.toSpringProperties("postgres://fantik:p%40ss%3Aword@dpg-abc.frankfurt-postgres.render.com:5432/fantik");

		assertThat(properties)
				.containsEntry("spring.datasource.url", "jdbc:postgresql://dpg-abc.frankfurt-postgres.render.com:5432/fantik")
				.containsEntry("spring.datasource.username", "fantik")
				.containsEntry("spring.datasource.password", "p@ss:word");
	}

	@Test
	void somethingThatIsNotPostgresIsRejectedWithAHint() {
		assertThatThrownBy(() -> DatabaseUrl.toSpringProperties("mysql://user:pw@host/db"))
				.hasMessageContaining("postgresql://");
		assertThatThrownBy(() -> DatabaseUrl.toSpringProperties("postgresql://user:pw@host"))
				.hasMessageContaining("имя базы");
	}

	@Test
	void withoutTheVariableNothingChanges() {
		DatabaseUrl.applyFromEnvironment(Map.of());

		assertThat(System.getProperty("spring.datasource.url")).isNull();
	}
}
