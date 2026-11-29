package com.finledger.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class FinancialLedgerApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(FinancialLedgerApiApplication.class, args);
	}

}
