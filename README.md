# Pak Constituent Connect

A web-based **lawyer consultation system for Pakistan**. Clients describe a legal problem, find a suitable
lawyer by area of law, city and case record, and send a consultation request. Lawyers manage requests and
publish their case record. A built-in **Constitution of Pakistan (1973) lookup** shows which rights apply to a
problem and which kind of lawyer is needed. An admin panel oversees all users and activity.

Built with **Java + Spring Boot 4** (web pages with **Thymeleaf**, data with **Spring Data JPA**) and an
embedded **H2 database**, so there is no database server to install.

---

## 1. Features

| Part | What it does |
|---|---|
| **Home page** | Short introduction; login only from the top bar |
| **Constitution Lookup** (no login) | All 328 entries (Preamble and every article up to the 27th Amendment, 2025) in simple words with official text; search by number or word; *Check a problem* matches a written problem to articles, next steps and the type of lawyer |
| **Client Portal** | Register / log in, submit legal issues, see matched articles, find lawyers (filter by specialization, city, availability), view a lawyer's cases, send consultation requests, track them, edit profile and password |
| **Lawyer Portal** | Accept or decline requests, add / edit / delete completed cases (court, year, side, result), set availability, edit profile and password |
| **Admin Panel** | Totals, all clients, lawyers, issues and requests; reset a user's password; delete an account |
| **Passwords** | Stored hashed; *Forgot password* checks full name + mobile number (5 tries per session) |

---

## 2. Tools required

| Tool | Needed for | Download |
|---|---|---|
| **JDK 17 or newer** (25 recommended), e.g. Eclipse Temurin | Compiling and running the code | https://adoptium.net/temurin/releases/ |
| **Visual Studio Code** (or IntelliJ IDEA / Eclipse) | Editing and running the code | https://code.visualstudio.com/ |
| **Extension Pack for Java** (VS Code extension) | Java support and the Run button in VS Code | https://marketplace.visualstudio.com/items?itemName=vscjava.vscode-java-pack |
| **Git** | Getting the code from GitHub | https://git-scm.com/downloads |
| **Maven** | Building | *Nothing to install:* the included wrapper (`mvnw` / `mvnw.cmd`) downloads it on the first build. Optional manual install: https://maven.apache.org/download.cgi |
| A web browser | Using the app | Edge, Chrome or Firefox |

**Only to make the Windows `.exe`** (section 5):

| Tool | Why | Download |
|---|---|---|
| **Windows Java runtime** (Temurin JRE, Windows x64, `.zip`) | Packed next to the `.exe` so the client needs no Java | https://adoptium.net/temurin/releases/?os=windows&arch=x64&package=jre |
| **Launch4j 3.50** | Wraps the app into a `.exe` | https://launch4j.sourceforge.net/ (files: https://sourceforge.net/projects/launch4j/files/launch4j-3/3.50/) |

**Optional:** PlantUML extension to view the UML diagram in `docs/UML.puml`:
https://marketplace.visualstudio.com/items?itemName=jebbs.plantuml

> **Windows tip:** while installing Temurin, choose **"Set JAVA_HOME variable"** and **"Add to PATH"**.
> Check the install with `java -version` and `javac -version` in a new terminal.

---

## 3. Get the code

```bash
git clone https://github.com/MuddasirAzam-065/PKC.git
cd PKC
```

The first build needs an internet connection; Maven saves the libraries in `~/.m2` (Windows: `C:\Users\<you>\.m2`).

---

## 4. Build and run

### a) In VS Code (easiest)

1. Install the JDK, VS Code and the **Extension Pack for Java** (links above).
2. **File > Open Folder…** and choose the `PKC` folder. Wait until the Java extension finishes loading the Maven project (bottom status bar).
3. Open `src/main/java/pk/pakconnect/MainApp.java` and click **Run** above `main`.
4. The browser opens **http://localhost:8080**. Stop the app with the red **Stop** button.

### b) From a terminal

| Step | Windows (Command Prompt / PowerShell) | Linux / macOS |
|---|---|---|
| Run straight from the code | `mvnw.cmd spring-boot:run` | `./mvnw spring-boot:run` |
| Build one runnable file | `mvnw.cmd -DskipTests package` | `./mvnw -DskipTests package` |
| Run that file | `java -jar target\pak-constituent-connect.jar` | `java -jar target/pak-constituent-connect.jar` |
| Stop the app | `Ctrl + C` | `Ctrl + C` |

The build makes `target/pak-constituent-connect.jar` (about 55 MB, everything included). It runs on any
computer with Java 17 or newer.

If a build says `No compiler is provided` or `JAVA_HOME is not set`, point `JAVA_HOME` at the JDK folder:

```bash
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-25...      # Windows (Command Prompt, this window only)
export JAVA_HOME=/path/to/jdk-25                                 # Linux / macOS
```

### c) Settings (optional)

Set these as environment variables before starting the app:

| Variable | Default | Meaning |
|---|---|---|
| `PORT` | `8080` | Port of the website |
| `PCC_OPEN_BROWSER` | `true` | Open the browser on start |
| `PCC_ADMIN_PASSWORD` | `admin123` | Admin password when the admin account is first created |

Example (Linux): `PORT=9090 PCC_OPEN_BROWSER=false java -jar target/pak-constituent-connect.jar`
Example (Windows): `set PORT=9090` then `java -jar target\pak-constituent-connect.jar`

---

## 5. Make the Windows app for a client (`.exe`, no Java needed)

The result is a folder the client copies and double-clicks; the source code is not included.

```
dist/PakConstituentConnect/
├── PakConstituentConnect.exe     ← the client double-clicks this
├── How-to-run.txt
└── app-files/
    ├── jre/                      ← Windows Java runtime
    └── data/                     ← created on first run (database)
```

Settings are in `packaging/windows/l4j.xml`; client instructions in `packaging/windows/How-to-run.txt`.

**On Windows** (PowerShell, in the `PKC` folder; Launch4j installed with its Windows installer):

```powershell
.\mvnw.cmd -DskipTests package
mkdir dist\PakConstituentConnect\app-files
Invoke-WebRequest "https://api.adoptium.net/v3/binary/latest/25/ga/windows/x64/jre/hotspot/normal/eclipse" -OutFile jre.zip
Expand-Archive jre.zip -DestinationPath jre-tmp
Move-Item jre-tmp\* dist\PakConstituentConnect\app-files\jre
Copy-Item packaging\windows\How-to-run.txt dist\PakConstituentConnect\
& "C:\Program Files (x86)\Launch4j\launch4jc.exe" packaging\windows\l4j.xml
Compress-Archive dist\PakConstituentConnect dist\PakConstituentConnect-Windows.zip
```

**On Linux** (makes the same Windows app):

```bash
./mvnw -DskipTests package
mkdir -p dist/PakConstituentConnect/app-files tools
curl -L -o tools/jre.zip "https://api.adoptium.net/v3/binary/latest/25/ga/windows/x64/jre/hotspot/normal/eclipse"
curl -L -o tools/launch4j.tgz "https://sourceforge.net/projects/launch4j/files/launch4j-3/3.50/launch4j-3.50-linux-x64.tgz/download"
tar xzf tools/launch4j.tgz -C tools
unzip -q tools/jre.zip -d tools/jre-tmp && mv tools/jre-tmp/* dist/PakConstituentConnect/app-files/jre
cp packaging/windows/How-to-run.txt dist/PakConstituentConnect/
java -jar tools/launch4j/launch4j.jar packaging/windows/l4j.xml
(cd dist && zip -qr PakConstituentConnect-Windows.zip PakConstituentConnect)
```

The Java runtime only needs downloading once; after a code change, repeat the build (`package`) and the
Launch4j line. `dist/` and `tools/` are not stored in Git.

**The client** copies the folder (USB or the zip) to the Desktop or Documents (not *Program Files*), double-clicks
`PakConstituentConnect.exe`, and on the warning *Windows protected your PC* clicks **More info > Run anyway**.
Needs 64-bit Windows 10/11, a browser and free port 8080. Closing the black window stops the app.

*Optional:* `.github/workflows/native-app.yml` builds a fully compiled (GraalVM native) `.exe` on GitHub
Actions: **Actions > Build app files > Run workflow**.

---

## 6. Accounts

| Role | Email | Password |
|---|---|---|
| Client (demo) | `client@demo.pk` | `demo123` |
| Lawyers (demo) | `lawyer1@demo.pk` … `lawyer10@demo.pk` | `demo123` |
| Admin | `admin@pakconnect.pk` | `admin123`, at **http://localhost:8080/login?role=admin** (not linked on the pages) |

Demo accounts and fictional example cases are created on the first run. Change the admin password after the
first login (*Profile & Password*).

## 7. Where the data is kept

Everything is in the `data/` folder next to where the app starts (in the Windows app: `app-files/data`):

- `pakconnect.mv.db`: H2 database (users, legal issues, consultation requests, lawyer cases)
- `constitution_articles.csv`: the Constitution dataset, created from the built-in copy if missing

Delete `data/` to start again with only the demo accounts. Copy it to back up.

---

## 8. Project structure

```
src/main/java/pk/pakconnect/
  MainApp.java        entry point; loads the articles, creates demo data, opens the browser
  Models.java         User (abstract) -> Client, Lawyer, Admin; LegalIssue; ConsultationRequest;
                      CaseRecord; ConstitutionArticle; enums Role, Specialization, statuses
  Repositories.java   Spring Data repositories (database access)
  Services.java       DataManager, ConstitutionMatcher, CsvFile, TextUtils, Validator, PasswordUtil
  Controllers.java    Home, Auth (login/register/forgot password), Client, Lawyer, Admin controllers,
                      GlobalExceptionHandler
  Exceptions.java     custom exceptions with readable messages
src/main/resources/
  templates/          Thymeleaf pages (index, constitution, login, register, forgot-password,
                      client/lawyer/admin dashboards, error, shared fragments)
  static/css/style.css
  constitution_articles.csv   built-in Constitution dataset
  application.properties      port, database and settings
  META-INF/native-image/      settings for the optional native build
packaging/windows/    Launch4j settings and client instructions for the .exe
docs/UML.puml         UML class diagram (PlantUML)
```

## 9. OOP concepts used

- **Inheritance:** `User` (abstract) → `Client`, `Lawyer`, `Admin`; `BaseController` → the controllers.
- **Polymorphism:** `getDashboardTitle()`, `getCity()`, `getProfileDetails()` differ per user type.
- **Encapsulation:** private fields with getters/setters; lists returned read-only.
- **Association:** Client 1 → many LegalIssues; Client ↔ Lawyer through ConsultationRequest; Lawyer 1 → many CaseRecords.
- **Abstraction:** repositories are interfaces implemented by Spring.
- **Exception handling:** custom exceptions, try-catch around file reading and number parsing, and a global handler that shows a clear error page.

## 10. Troubleshooting

| Problem | Fix |
|---|---|
| `Port 8080 was already in use` | Close the other copy of the app, or start with `PORT=9090` |
| `javac` / `No compiler is provided` | A JRE is installed instead of a JDK: install the JDK and set `JAVA_HOME` |
| First build is slow or fails offline | It downloads Maven and the libraries; connect to the internet once |
| Page looks old after a change | Reload with `Ctrl + F5` |
| Login data lost | The data lives in `data/` where the app was started; start it from the same folder |
