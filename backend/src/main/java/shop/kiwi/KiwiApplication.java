package shop.kiwi;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class KiwiApplication {
  @org.springframework.context.annotation.Bean
  com.fasterxml.jackson.databind.ObjectMapper jacksonObjectMapper() {
    return new com.fasterxml.jackson.databind.ObjectMapper();
  }

  @org.springframework.context.annotation.Bean
  org.springframework.http.converter.json.MappingJackson2HttpMessageConverter jackson2Converter(
      com.fasterxml.jackson.databind.ObjectMapper mapper) {
    return new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(mapper);
  }

  public static void main(String[] args) {
    SpringApplication.run(KiwiApplication.class, args);
  }
}
