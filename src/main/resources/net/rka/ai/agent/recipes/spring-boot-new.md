---
steps: plan
keywords: new spring boot, create a spring boot, create spring boot, generate a spring boot, scaffold a spring boot, bootstrap a spring boot, set up a spring boot, spring initializr
---
New Spring Boot project (Gradle, unless the request says Maven):
- Do not write build.gradle or any build file by hand, and do not install Gradle or Maven: generate the project with Spring Initializr. It includes the Gradle wrapper (gradlew.bat and gradlew), which downloads Gradle itself on first use, so "gradle: not installed" does not matter.
- The plan's "setup" has ONE command (PowerShell, working directory empty = the trusted folder) that makes the project; without it there is no build.gradle and nothing builds. NAME is the project's folder name. Keep bootVersion=4.2.0: the test imports of the know-how are for it.
  curl.exe -sSL "https://start.spring.io/starter.zip?type=gradle-project&language=java&bootVersion=4.2.0&groupId=com.example&artifactId=NAME&name=NAME&packageName=com.example.PACKAGE&dependencies=web" -o NAME.zip; New-Item -ItemType Directory -Force NAME | Out-Null; tar.exe -xf NAME.zip -C NAME; Remove-Item NAME.zip
  PACKAGE is NAME without hyphens or dots, lower case (spring-boot-test becomes springboottest, the application class SpringBootTestApplication). If the request says Maven instead: type=maven-project, and the verify command is ".\mvnw.cmd -q test".
- dependencies=web is Spring MVC (the usual REST API). For WebFlux or a reactive request write dependencies=webflux instead (never both). Add only what was asked, comma separated: a database is data-jpa,h2 with web and data-r2dbc,h2 with webflux; others: actuator, validation, security.
- It creates NAME/build.gradle, NAME/settings.gradle, NAME/gradlew.bat, NAME/src/main/java/com/example/PACKAGE/<Name>Application.java and NAME/src/test/java/com/example/PACKAGE/<Name>ApplicationTests.java. Do not plan a change to them unless the request needs one.
- Then plan what the request adds, all of it in this one plan (the controller AND its test are two changes of the same plan, never one now and one later), as new files under NAME/src/main/java/com/example/PACKAGE/ and NAME/src/test/java/com/example/PACKAGE/, written as the know-how of its web stack below says.
- Verify command: ".\gradlew.bat test" with the working directory NAME. The first run downloads Gradle and the dependencies and can take a minute or two: that is normal.
