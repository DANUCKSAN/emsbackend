package com.sihe.emsbackend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class EmsbackendApplication {

	public static void main(String[] args) {
		SpringApplication.run(EmsbackendApplication.class, args);
	}

}
