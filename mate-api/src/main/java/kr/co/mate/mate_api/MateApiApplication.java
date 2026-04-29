package kr.co.mate.mate_api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import org.springframework.retry.annotation.EnableRetry;

@EnableRetry
@SpringBootApplication
public class MateApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(MateApiApplication.class, args);
	}

}
