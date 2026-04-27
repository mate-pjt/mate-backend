package kr.co.mate.mate_api;

import org.springframework.boot.SpringApplication;

public class TestMateApiApplication {

	public static void main(String[] args) {
		SpringApplication.from(MateApiApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
