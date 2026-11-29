---
keywords: webflux, spring webflux, reactive, project reactor, webtestclient
build: spring-boot-starter-webflux
imports: reactor.core.publisher.Flux, reactor.core.publisher.Mono, org.springframework.web.bind.annotation.RestController, org.springframework.web.bind.annotation.RequestMapping, org.springframework.web.bind.annotation.GetMapping, org.springframework.web.bind.annotation.PostMapping, org.springframework.web.bind.annotation.PutMapping, org.springframework.web.bind.annotation.DeleteMapping, org.springframework.web.bind.annotation.PatchMapping, org.springframework.web.bind.annotation.PathVariable, org.springframework.web.bind.annotation.RequestParam, org.springframework.web.bind.annotation.RequestBody, org.springframework.web.bind.annotation.ResponseStatus, org.springframework.http.ResponseEntity, org.springframework.http.HttpStatus, org.springframework.http.MediaType, org.springframework.stereotype.Service, org.springframework.stereotype.Component, org.springframework.beans.factory.annotation.Autowired, org.springframework.boot.webflux.test.autoconfigure.WebFluxTest, org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient, org.springframework.test.web.reactive.server.WebTestClient, org.springframework.boot.test.context.SpringBootTest, org.junit.jupiter.api.Test
---
Spring WebFlux (reactive web stack) in Spring Boot 4: every endpoint returns Mono (one value) or Flux (many) from reactor.core.publisher; never .block(), never MockMvc or spring-boot-starter-web(mvc) in this project.
- A controller: @RestController class; @GetMapping("/hello") Mono<String> hello() { return Mono.just("Hello"); }. Imports org.springframework.web.bind.annotation.GetMapping, RestController and reactor.core.publisher.Mono.
- A web test (Boot 4 packages): @WebFluxTest(HelloController.class) on the class (org.springframework.boot.webflux.test.autoconfigure.WebFluxTest), @Autowired WebTestClient webTestClient (org.springframework.test.web.reactive.server.WebTestClient); @Test void helloReturnsHello() { webTestClient.get().uri("/hello").exchange().expectStatus().isOk().expectBody(String.class).isEqualTo("Hello"); } (org.junit.jupiter.api.Test). No static imports and no "throws Exception" are needed.
- An integration test of the whole application: @SpringBootTest and @AutoConfigureWebTestClient (org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient) with @Autowired WebTestClient webTestClient. A whole test method (passed in a real build; each request is one chain that starts at webTestClient and ends with its last assertion; expectBody() comes once, right after expectStatus()):
  @Test
  void createThenList() {
      webTestClient.post().uri("/products").contentType(MediaType.APPLICATION_JSON)
          .bodyValue("{\"name\":\"Lamp\",\"category\":\"Lighting\"}").exchange()
          .expectStatus().isOk()
          .expectBody().jsonPath("$.name").isEqualTo("Lamp");
      webTestClient.get().uri("/products").exchange()
          .expectStatus().isOk()
          .expectBody().jsonPath("$[?(@.name == 'Lamp')]").exists();
  } (Product is only the example: use the request's names.) A query parameter goes in the uri: uri("/products?category=Lighting"). Write JSON as a plain string: no ObjectMapper (Boot 4 has Jackson 3). The assertions that exist: expectStatus().isOk() / isNotFound() / isCreated(), expectBody(String.class).isEqualTo(...), expectBody().jsonPath(...).isEqualTo(...) / .exists() / .doesNotExist(), expectBodyList(Product.class).hasSize(n) / contains(...) only (there is no hasSizeGreaterThan...); to check an item in a list use jsonPath, e.g. jsonPath("$[?(@.name == 'Lamp')]").exists().
- A test of a search or a filter proves that it filters: it makes one item that matches and one that does not, then checks both in the one answer: .expectBody().jsonPath("$[?(@.category == 'Lighting')]").exists().jsonPath("$[?(@.category == 'Garden')]").doesNotExist().
- Verified in a real Boot 4.2.0 build.
