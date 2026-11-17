package dev.fantik;

import dev.fantik.config.DatabaseUrl;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@ConfigurationPropertiesScan
public class FantikApplication {

	public static void main(String[] args) {
		// На хостинге прогресс хранится во внешнем PostgreSQL из DATABASE_URL, локально — в файле H2
		DatabaseUrl.applyFromEnvironment(System.getenv());
		SpringApplication.run(FantikApplication.class, args);
	}
}
