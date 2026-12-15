package com.project.smartsearchsystem;

import com.project.smartsearchsystem.config.SearchProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.annotation.EnableCaching;

@SpringBootApplication
@EnableCaching
@EnableConfigurationProperties(SearchProperties.class)
public class SmartsearchsystemApplication {

	public static void main(String[] args) {
		SpringApplication.run(SmartsearchsystemApplication.class, args);
	}

}
