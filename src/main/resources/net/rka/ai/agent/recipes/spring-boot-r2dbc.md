---
keywords: r2dbc, spring data r2dbc, reactive repository, reactive database, reactive persistence
build: spring-boot-starter-data-r2dbc
unless: jpa, spring-boot-starter-data-jpa
imports: org.springframework.data.annotation.Id, org.springframework.data.relational.core.mapping.Table, org.springframework.data.relational.core.mapping.Column, org.springframework.data.repository.reactive.ReactiveCrudRepository, org.springframework.data.r2dbc.repository.Query, org.springframework.data.repository.query.Param, reactor.core.publisher.Flux, reactor.core.publisher.Mono
---
A Spring Data R2DBC feature (reactive database access) in a Spring Boot 4 WebFlux Gradle project (files under src/main/java/com/example/PACKAGE/, the package of the existing application class). Product (name, category) is only the example: use the request's own names and fields, and only the operations it asks for.
- build.gradle: if dependencies { } lacks them, ONE patch that adds (an in-memory H2 database, nothing else to install):
  implementation 'org.springframework.boot:spring-boot-starter-data-r2dbc'
  runtimeOnly 'com.h2database:h2'
  runtimeOnly 'io.r2dbc:r2dbc-h2'
  testImplementation 'org.springframework.boot:spring-boot-starter-data-r2dbc-test'
- R2DBC creates no tables: create src/main/resources/schema.sql (Spring Boot runs it at start) with one CREATE TABLE IF NOT EXISTS per entity, e.g. CREATE TABLE IF NOT EXISTS product (id BIGINT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(255), category VARCHAR(255));
- Everything in ONE plan, each file after the ones it uses: the build.gradle patch, schema.sql, the entity, the repository, the service, the controller, the integration test. Every file uses the exact names of the files made before it (the job lists their members).
- Entity: class Product with @Table on the class WITHOUT a name (@Table("product") is quoted and H2 keeps the table in upper case: "Table product not found"), @Id private Long id; the fields; a public no-argument constructor, a constructor with the fields (not the id), getters and setters. Imports org.springframework.data.annotation.Id and org.springframework.data.relational.core.mapping.Table: never jakarta.persistence (that is JPA).
- Repository: public interface ProductRepository extends ReactiveCrudRepository<Product, Long> (org.springframework.data.repository.reactive.ReactiveCrudRepository), nothing else. Only when the request asks to search or filter by a field: a derived method, e.g. Flux<Product> findByCategory(String category);
- Service: @Service class with a constructor that takes the repository; Flux<Product> findAll(), Mono<Product> findById(Long id), Mono<Product> create(Product product) { return repository.save(product); }.
- Controller: @RestController @RequestMapping("/products"), constructor with the service; @GetMapping Flux<Product> list(); @GetMapping("/{id}") Mono<ResponseEntity<Product>> get(@PathVariable Long id) { return service.findById(id).map(ResponseEntity::ok).defaultIfEmpty(ResponseEntity.notFound().build()); } @PostMapping Mono<Product> create(@RequestBody Product product).
- Integration test with WebTestClient as the WebFlux know-how says. The tests of a class share one database: assert on what the test itself made (its own values), not on a total count of rows.
- Verify command: ".\gradlew.bat test". Verified in a real Boot 4.2.0 build.
