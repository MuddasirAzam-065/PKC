# Pak Constituent Connect

Java web-based lawyer consultation system for Pakistan: clients find lawyers by area of law and city, see their case records and send consultation requests. A Constitution of Pakistan (1973) lookup helps clients see which rights apply and which kind of lawyer they need.
Built with **Spring Boot**, **Thymeleaf** pages and an embedded **H2 database** (Spring Data JPA).

## Run it

Needs **Java 17 or newer** (a JDK). Maven does not need to be installed: the wrapper downloads it.

```bash
./mvnw spring-boot:run          # Linux / macOS
mvnw.cmd spring-boot:run        # Windows
```

The front page opens in the browser at **http://localhost:8080**. Stop the app with `Ctrl+C`.

To build one runnable file instead:

```bash
./mvnw package
java -jar target/pak-constituent-connect.jar
```

**In an IDE** (IntelliJ IDEA, Eclipse, VS Code): open the folder as a Maven project and run `pk.pakconnect.MainApp`.

## Demo accounts (created on the first run, password `demo123`)

| Role | Email |
|---|---|
| Client | `client@demo.pk` |
| Lawyers | `lawyer1@demo.pk` to `lawyer10@demo.pk` (different specializations and cities; lawyer10 is not available) |

The demo lawyers are fictional. Their Bar Council IDs start with `DEMO-`.

## Admin panel

Open it at http://localhost:8080/login?role=admin (there is no link to it on the pages).
The admin account is created on startup if there is none: `admin@pakconnect.pk`, password `admin123`.
Change this password after the first login (Profile & Password tab).

The admin panel shows the overview figures, all clients, all lawyers, all legal issues and all consultation
requests. The admin can set a new password for any client or lawyer and delete an account (with its issues
and requests).

## Lawyer case record

In the Lawyer Portal, the **My Cases** tab lets a lawyer add, edit and delete completed cases: title, type of
case, case number, court, city, year decided, side represented (petitioner, respondent, complainant, accused),
result (won, lost, settled, dismissed, withdrawn) and what the case was about. Clients see each lawyer's totals
("12 cases, 9 won") in the lawyer lists and open the full record with **View Cases**. The demo lawyers get three
fictional example cases each on the first run.

## Passwords

- **Change password:** in the client, lawyer and admin dashboards, tab *Profile & Password*.
- **Forgot password:** link on the client and lawyer login pages. Step 1 asks for the full name and the
  registered mobile number; if they match one account, step 2 sets a new password. After 5 wrong attempts the
  form stops accepting tries in that browser session. The admin password cannot be reset this way.

## Where the data is kept

Everything is in the `data/` folder next to where the app is started:

| File | What it holds |
|---|---|
| `data/pakconnect.mv.db` | H2 database: tables `users`, `legal_issues`, `consultation_requests`, `lawyer_cases` (+ `issue_articles`, `issue_steps`) |
| `data/constitution_articles.csv` | The Constitution dataset: all 328 entries (the Preamble and every article, including inserted and omitted ones, up to the 27th Amendment) with summary, keywords, next steps and official text. Created from the built-in set if missing, and refreshed if it has fewer articles than the app. |

Delete the `data/` folder to start again with only the demo accounts.

## Project structure

One Java file per module, all in the package `pk.pakconnect`:

```
src/main/java/pk/pakconnect/
  MainApp.java        @SpringBootApplication entry point; loads the articles, creates demo data, opens the browser
  Models.java         User (abstract) -> Client, Lawyer, Admin; LegalIssue; ConsultationRequest; ConstitutionArticle;
                      MatchResult; enums Role, Specialization, IssueStatus, RequestStatus
  Repositories.java   UserRepository, LegalIssueRepository, ConsultationRequestRepository, CaseRecordRepository
  Services.java       DataManager, ConstitutionMatcher, CsvFile, TextUtils, Validator, PasswordUtil
  Controllers.java    HomeController, AuthController (login, register, forgot password), ClientController,
                      LawyerController, AdminController, GlobalExceptionHandler (@ControllerAdvice)
  Exceptions.java     InvalidInputException, DuplicateUserException, AuthenticationException, ...
src/main/resources/
  templates/          index, constitution, login, register, forgot-password, client-dashboard,
                      lawyer-dashboard, admin-dashboard, error,
                      fragments (shared header, messages, result, profile)
  static/css/style.css
  constitution_articles.csv   default Constitution dataset
  application.properties      port, database file, settings
docs/UML.puml         UML class diagram (PlantUML)
```

## OOP features (for the viva)

- **Inheritance:** `User` (abstract) is the parent of `Client`, `Lawyer` and `Admin`; `BaseController` is the parent of the five controllers.
- **Polymorphism:** `getDashboardTitle()`, `getCity()` and `getProfileDetails()` behave differently for clients, lawyers and admins.
- **Encapsulation:** all fields are private, with getters and setters; lists are returned read-only.
- **Association:** Client 1 to 0..* LegalIssue; Client and Lawyer linked through ConsultationRequest; LegalIssue to ConstitutionArticle through the matched article numbers.
- **Abstraction through interfaces:** the three repositories are interfaces; Spring writes their code.
- **Exception handling:** custom exceptions with readable messages; file reading wrapped in try-catch
  (`IOException`, `FileNotFoundException`); number parsing in `NumberFormatException`;
  `GlobalExceptionHandler` shows a clear page instead of a stack trace.

## Rendering the UML diagram

Install the **PlantUML** extension in VS Code or IntelliJ and open `docs/UML.puml`, or paste the file into
https://www.plantuml.com/plantuml and export it as PNG.
