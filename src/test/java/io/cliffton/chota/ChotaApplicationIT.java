package io.cliffton.chota;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfig.class)
class ChotaApplicationIT {

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void contextLoadsAndMigrationApplied() {
		assertThat(jdbc.queryForObject("select count(*) from link", Integer.class)).isZero();
	}
}
