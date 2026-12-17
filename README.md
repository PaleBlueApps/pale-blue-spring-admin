# Pale Blue Spring Admin

A lightweight Spring Boot admin UI that auto-discovers your JPA entities and provides simple list and detail pages to browse and edit data in your database. Create, update, and delete records directly from the UI — no database console or custom REST endpoints required. It is designed to be dropped into an existing Spring Boot application with minimal setup.

[![Maven Central](https://img.shields.io/maven-central/v/com.paleblueapps/springadmin.svg?label=Maven%20Central)](https://central.sonatype.com/artifact/com.paleblueapps/springadmin)

## Key features
- Zero controller code in your app – auto-configuration wires everything
- Auto-discovers JPA entities via the JPA metamodel
- Full CRUD – create, update, and delete records (including bulk delete) directly from the UI, with forms auto-generated from your JPA annotations ([read more](https://www.paleblueapps.com/rockandnull/spring-boot-admin-crud-custom-ui/))
- Edit related records inside their parent's form, like Django admin inlines (`@AdminInline`)
- Thymeleaf-based UI for list and detail views
- Configurable base path, title, and pagination
- Optional index-page fragment slots for custom dashboard panels
- Secured by default with its own login page (Spring Security), or plug in your own security

## Screenshots

| Light | Dark |
|---|---|
| ![Dashboard with store overview](https://github.com/user-attachments/assets/756135c7-0df7-42e8-95d7-33b6daeab616) | ![Dashboard in dark mode](https://github.com/user-attachments/assets/7b56fcd9-157f-42cd-b921-56cc3b576760) |
| ![Customer edit form with linked records](https://github.com/user-attachments/assets/8cefdf2e-b424-4f30-9f5b-3558c2e7ab6a) | ![Customer edit form in dark mode](https://github.com/user-attachments/assets/52952f97-2a40-47e6-b707-8263af1573b3) |

## Requirements
- Spring Boot 4.0+
- Kotlin 2.2+, if your app is written in Kotlin
- Spring Web
- Spring Data JPA (and a working JPA provider + datasource)
- Spring Security (`spring-boot-starter-security`), unless you turn the admin's security off (see [6](#6-securing-the-admin-ui))

### 1) Add the dependency

Gradle (Kotlin DSL)

```kotlin
dependencies {
    implementation("com.paleblueapps:springadmin:VERSION-HERE")
}
```

Maven

```xml
<dependency>
  <groupId>com.paleblueapps</groupId>
  <artifactId>springadmin</artifactId>
  <version>VERSION-HERE</version>
</dependency>
```

### 2) Configure properties (application.yml or application.properties)
The library is enabled by default. You can control the base path, UI title, and pagination.

#### application.properties example
```properties
spring.data.admin.enabled=true
spring.data.admin.base-path=/admin
spring.data.admin.ui.title=My Admin
spring.data.admin.ui.logo-url=/my-logo.svg
spring.data.admin.ui.index-fragments.before-entities[0]=admin/my-panel :: content
spring.data.admin.pagination.default-size=25
spring.data.admin.pagination.max-size=200
spring.data.admin.security.username=${ADMIN_USERNAME}
spring.data.admin.security.password=${ADMIN_PASSWORD}
```

#### application.yml example:
```yaml
spring:
  data:
    admin:
      enabled: true
      base-path: /admin
      ui:
        title: My Admin
        logo-url: /my-logo.svg # optional, shown in the header and as the favicon
        index-fragments:
          before-entities:
            - admin/my-panel :: content
      pagination:
        default-size: 25
        max-size: 200
      security:
        username: ${ADMIN_USERNAME}
        password: ${ADMIN_PASSWORD}
```

### 3) Ensure JPA is set up
- Add your entities annotated with @Entity
- Configure a datasource and JPA provider (e.g., Hibernate)
- The admin UI discovers entities from the JPA metamodel. Entities must have a single @Id field.

### 4) Run and access the UI
- Start your Spring Boot app
- Navigate to http://localhost:8080/admin (or whatever `spring.data.admin.base-path` you configured) and log in

### 5) Customizing the Admin UI

#### 5a) Add custom computed fields to your entities
You can add read-only "computed" fields to your entities using the `@AdminComputedField` annotation. These fields will appear in both the list and detail views.

```kotlin
import com.paleblueapps.springadmin.annotation.AdminComputedField

@Entity
class User(
    @Id @GeneratedValue
    var id: Long? = null,
    var firstName: String,
    var lastName: String,
) {
    @AdminComputedField("Full Name")
    fun getFullName(): String = "$firstName $lastName"
}
```

The annotation can be applied to functions or property getters. The `name` parameter defines the label shown in the UI.

#### 5b) Edit related records inside the parent form
Mark a `@OneToMany(mappedBy = ...)` collection with `@AdminInline` and its records become an editable table in the parent's form, like an inline in Django admin. For example, an order's items can be added, changed and deleted while adding or editing the order:

```kotlin
import com.paleblueapps.springadmin.annotation.AdminInline

@Entity
class Order(
    @Id @GeneratedValue
    var id: Long? = null,
    var orderNumber: String,
    @AdminInline(extra = 1)
    @OneToMany(mappedBy = "order")
    var items: MutableList<OrderItem> = mutableListOf(),
)

@Entity
class OrderItem(
    @Id @GeneratedValue
    var id: Long? = null,
    @ManyToOne
    var order: Order,
    @ManyToOne
    var product: Product,
    var quantity: Int,
)
```

- Each existing record is a row you can edit in place or tick to delete. `extra` sets how many blank rows are offered for new records (default 1), and **+ Add another** adds more. Blank rows left empty are ignored.
- The link back to the parent (`order` above) isn't shown; it's set when saving.
- The parent and all its rows are saved together: if any row is invalid or the database refuses it, nothing is saved and the form shows why.
- The collection must be a `@OneToMany(mappedBy = ...)` of another admin entity.

Inlines are opt-in because every row is shown and saved with the parent. Use them for records that belong to their parent and stay few, like order items. Larger or independent collections, like a customer's orders, are better left to the related records tables and their own pages.

#### Required fields
Not-null numbers, dates, JSON and linked records are required in the form. A not-null text can be saved blank; to require one, annotate it with Bean Validation's `@NotBlank` (in Kotlin, `@field:NotBlank` or `@get:NotBlank`). The admin checks it even if your app has no validator.

#### JSON columns
A `@JdbcTypeCode(SqlTypes.JSON)` field is edited as JSON text, read and written by the same mapper Hibernate stores it with. JSON that doesn't fit the field's type is refused and nothing is saved. Fields of other types the form can't read back from text, such as embedded values, are shown read-only.

#### 5c) Add custom content to the admin index page
You can inject Thymeleaf fragments before or after the entity list on the dashboard without overriding `sda/index.html`.

**1. Configure the fragments in your `application.yml`**
```yaml
spring:
  data:
    admin:
      ui:
        index-fragments:
          before-entities:
            - admin/header-note :: content
          after-entities:
            - admin/footer-note :: content
```

**2. Create the fragment template**
Create a file at `src/main/resources/templates/admin/header-note.html`:
```html
<!doctype html>
<html xmlns:th="http://www.thymeleaf.org" lang="en">
  <body>
    <section th:fragment="content" class="my-4 p-4 bg-blue-50 border border-blue-200 rounded">
      <h2 class="text-lg font-bold">Custom dashboard panel</h2>
      <p th:text="${tokenCount}">0</p>
    </section>
  </body>
</html>
```

**3. Provide dynamic data (optional)**
If your fragment needs dynamic data, use a `@ControllerAdvice` targeting `AdminIndexController`.

```kotlin
@ControllerAdvice(assignableTypes = [AdminIndexController::class])
class AdminIndexAdvice {
    @ModelAttribute("tokenCount")
    fun tokenCount(): Long = 42
}
```

### 6) Securing the admin UI
The admin is secured by default. With Spring Security on the classpath it gets its own login page at `{base-path}/login`, and only the user you configure can sign in:

```yaml
spring:
  data:
    admin:
      security:
        username: ${ADMIN_USERNAME}
        password: ${ADMIN_PASSWORD} # plain text, or encoded with its prefix, e.g. {bcrypt}$2a$10$...
        role: ADMIN # optional, the default
        login-limit: # optional, these are the defaults
          enabled: true
          max-failures: 5 # failed logins in a row from one IP address...
          lockout: 15m # ...lock it out for this long after its last failure
        session: # optional, these are the defaults
          in-memory: true # false: use your app's sessions and their timeout
          timeout: 30m # log out after this long without using the admin
```

- Logins are rate limited: after `max-failures` failed attempts, that IP address can't log in, even with the right password, until `lockout` has passed. The counts are kept in memory, so each instance of your app counts on its own.
- Behind a proxy or load balancer, set `server.forward-headers-strategy=native` (or `framework`) so the admin sees each client's own IP address. Otherwise every client shares the proxy's address, and one client's failed attempts lock everyone out.
- The admin's login is kept in the server's memory and ends after `session.timeout` without using the admin, whatever your app's own session timeout is. Your app's logins aren't affected. (If your app keeps its sessions in the server's memory too, they share one session, so an app timeout shorter than this ends both.)
- If your app stores its sessions with Spring Session (in a database, Redis...), the admin's login stays out of them and has its own cookie. Admins log in again after a restart. If you run several instances without sticky sessions, set `session.in-memory` to `false`, or admins are logged out whenever another instance answers.
- The admin's login also stays with your app's sessions, with a warning at startup, if you set `server.servlet.session.cookie.name` (both logins would share that one cookie) or a `server.servlet.session.cookie.path` that doesn't cover the admin. If you name Spring Session's cookie with your own `CookieSerializer`, don't call it `JSESSIONID`, for the same reason.
- Only the admin's pages are covered. The rest of your app keeps its own security, including Spring Boot's default if you rely on it.
- The admin's forms are protected against cross-site requests (CSRF). Keep CSRF on if you secure the admin yourself: the admin's forms already send the token.
- Without Spring Security, the app won't start unless you set `spring.data.admin.security.enabled=false`. Only do that if something else protects the admin's pages.

#### Use your own security instead
To sign in with your app's users or SSO, define a `SecurityFilterChain` bean named `adminSecurityFilterChain`. The admin then uses yours and doesn't need a username or password. You can still use the admin's login page:

```kotlin
@Bean
@Order(1)
fun adminSecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
    http
        .securityMatcher("/admin", "/admin/**") // your base path
        .authorizeHttpRequests {
            it.requestMatchers("/admin/login").permitAll()
            it.anyRequest().hasRole("ADMIN")
        }
        .formLogin { it.loginPage("/admin/login").defaultSuccessUrl("/admin", false).failureUrl("/admin/login?error") }
        .logout { it.logoutUrl("/admin/logout").logoutSuccessUrl("/admin/login?logout") }
    return http.build()
}
```

## Run the example project
The repository includes an `example` module that serves as a demo Spring Boot application.
It showcases how Spring Admin can represent complex database relationships in a clean, modern admin UI.

### Run via Gradle
- Navigate to the root directory of spring-admin.
- Run the following command:

```shell
./gradlew bootRun
```

### Run via IntelliJ IDEA
- Open the project in IntelliJ IDEA
- Run the `ExampleApplication` class from the IDE

### Accessing the Admin UI
- Once the application is running, navigate to `http://localhost:8080/admin` on your web browser and log in as `admin` / `admin`.
