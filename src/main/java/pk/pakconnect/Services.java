package pk.pakconnect;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/*
 * SERVICES MODULE
 * DataManager (all saving and loading), ConstitutionMatcher (keyword matching engine)
 * and the helpers they use: reading the CSV file, splitting text into words, checking
 * form input and hashing passwords.
 */

// ---------------------------------------------------------------- DataManager

/**
 * Saves and loads users, issues and consultation requests through the repositories
 * (H2 database), and reads the Constitution articles from constitution_articles.csv.
 * Every rule about the data (validation, unique email, who may do what) is checked here.
 */
@Service
@Transactional(rollbackFor = Exception.class)
class DataManager {
    private static final Logger LOG = LoggerFactory.getLogger(DataManager.class);

    static final String ARTICLES_FILE = "constitution_articles.csv";
    static final int MAX_MESSAGE_LENGTH = 2000;

    private final UserRepository users;
    private final LegalIssueRepository issues;
    private final ConsultationRequestRepository requests;
    private final CaseRecordRepository cases;
    private final Path dataDir;

    DataManager(UserRepository users, LegalIssueRepository issues, ConsultationRequestRepository requests,
                CaseRecordRepository cases, @Value("${pcc.data-dir:data}") String dataDir) {
        this.users = users;
        this.issues = issues;
        this.requests = requests;
        this.cases = cases;
        this.dataDir = Paths.get(dataDir);
    }

    // ---- Constitution file

    /**
     * Reads the articles from data/constitution_articles.csv. If the file is missing it is
     * first created from the default set built into the app. If it cannot be read, the
     * default set is used so the app still works.
     */
    @Transactional(readOnly = true)
    public List<ConstitutionArticle> loadConstitutionArticles() {
        Path file = dataDir.resolve(ARTICLES_FILE);
        try {
            if (!Files.exists(file)) {
                createDefaultArticlesFile(file);
            }
            List<ConstitutionArticle> list;
            try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                list = CsvFile.readArticles(reader);
            }
            int builtIn = countBuiltInArticles();
            if (list.size() < builtIn) {
                // the file was made by an older version of the app with fewer articles: refresh it
                LOG.info("{} has {} articles, the app has {}. Updating the file.", file, list.size(), builtIn);
                createDefaultArticlesFile(file);
                try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    list = CsvFile.readArticles(reader);
                }
            }
            LOG.info("Loaded {} Constitution articles from {}", list.size(), file.toAbsolutePath());
            return list;
        } catch (FileNotFoundException e) {
            LOG.warn("{} was not found ({}). Using the built-in articles.", file, e.getMessage());
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("{} could not be read ({}). Using the built-in articles.", file, e.getMessage());
        }
        try (BufferedReader reader = defaultArticles()) {
            return CsvFile.readArticles(reader);
        } catch (IOException e) {
            throw new DataFileException("The built-in Constitution articles could not be read.", e);
        }
    }

    /** Copies the default set (inside the app) to the data folder with BufferedReader/BufferedWriter. */
    private void createDefaultArticlesFile(Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (BufferedReader in = defaultArticles();
             BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = in.readLine()) != null) {
                out.write(line);
                out.newLine();
            }
        }
        LOG.info("Created {} with the default set of articles", file.toAbsolutePath());
    }

    /** Number of articles in the set built into the app (0 if it cannot be read). */
    private static int countBuiltInArticles() {
        try (BufferedReader reader = defaultArticles()) {
            return CsvFile.readArticles(reader).size();
        } catch (IOException | IllegalArgumentException e) {
            return 0;
        }
    }

    private static BufferedReader defaultArticles() throws FileNotFoundException {
        InputStream in = DataManager.class.getResourceAsStream("/" + ARTICLES_FILE);
        if (in == null) {
            throw new FileNotFoundException("built-in " + ARTICLES_FILE);
        }
        return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    // ---- registration and login

    public Client registerClient(String name, String email, String phone, String city,
                                 String password, String confirmPassword)
            throws InvalidInputException, DuplicateUserException {
        String cleanName = Validator.requireName(name);
        String cleanEmail = Validator.requireEmail(email);
        String cleanPhone = Validator.requirePhone(phone);
        String cleanCity = Validator.requireLength("City", city, 2, 40);
        Validator.requirePassword(password, confirmPassword);
        ensureEmailIsFree(cleanEmail);
        Client client = new Client(nextId("C-", users::existsById), cleanName, cleanEmail, password, cleanPhone, cleanCity);
        return users.save(client);
    }

    public Lawyer registerLawyer(String name, String email, String phone, String city, String password,
                                 String confirmPassword, String barCouncilId, String specializationName,
                                 String experienceYearsText)
            throws InvalidInputException, DuplicateUserException {
        String cleanName = Validator.requireName(name);
        String cleanEmail = Validator.requireEmail(email);
        String cleanPhone = Validator.requirePhone(phone);
        String cleanCity = Validator.requireLength("City", city, 2, 40);
        String cleanBarId = Validator.requireBarCouncilId(barCouncilId);
        Specialization specialization = Validator.parseSpecialization(specializationName);
        int years = Validator.parseExperienceYears(experienceYearsText);
        Validator.requirePassword(password, confirmPassword);
        ensureEmailIsFree(cleanEmail);
        if (users.existsLawyerWithBarCouncilId(cleanBarId)) {
            throw new DuplicateUserException("A lawyer with Bar Council ID " + cleanBarId + " is already registered.");
        }
        Lawyer lawyer = new Lawyer(nextId("L-", users::existsById), cleanName, cleanEmail, password, cleanPhone,
                cleanCity, cleanBarId, specialization, years);
        return users.save(lawyer);
    }

    private void ensureEmailIsFree(String email) throws DuplicateUserException {
        if (users.existsByEmailIgnoreCase(email)) {
            throw new DuplicateUserException("An account with the email " + email + " already exists. Please log in instead.");
        }
    }

    /** Checks email and password, and that the account belongs to the portal used (client or lawyer). */
    @Transactional(readOnly = true)
    public User authenticateUser(String email, String password, Role expectedRole)
            throws InvalidInputException, AuthenticationException {
        String cleanEmail = Validator.requireNonBlank("Email", email);
        if (password == null || password.isEmpty()) {
            throw new InvalidInputException("Password", "Password cannot be empty.");
        }
        User user = users.findByEmailIgnoreCase(cleanEmail).orElse(null);
        if (user == null || !user.verifyPassword(password)) {
            throw new AuthenticationException("Incorrect email or password.");
        }
        if (expectedRole != null && user.getRole() != expectedRole) {
            String kind = user.getRole().getDisplayName();
            throw new AuthenticationException("This account is registered as " + (kind.startsWith("A") ? "an " : "a ") + kind
                    + ". Please use the " + user.getRole().getDisplayName() + " Portal.");
        }
        return user;
    }

    @Transactional(readOnly = true)
    public User findUser(String userId) {
        return userId == null ? null : users.findById(userId).orElse(null);
    }

    public void updateContactDetails(User user, String phone, String city) throws InvalidInputException {
        user.setPhone(Validator.requirePhone(phone));
        user.setCity(Validator.requireLength("City", city, 2, 40));
        users.save(user);
    }

    public void changePassword(User user, String currentPassword, String newPassword, String confirm)
            throws InvalidInputException, AuthenticationException {
        Validator.requirePassword(newPassword, confirm);
        if (!user.changePassword(currentPassword, newPassword)) {
            throw new AuthenticationException("Your current password is incorrect.");
        }
        users.save(user);
    }

    // ---- forgot password

    /**
     * Forgot password, step 1: finds the client or lawyer account registered with this
     * full name and mobile number. The name is compared without regard to capital letters.
     */
    @Transactional(readOnly = true)
    public User findAccountForReset(Role role, String name, String phone)
            throws InvalidInputException, AuthenticationException {
        String cleanName = Validator.requireNonBlank("Full name", name);
        String cleanPhone = Validator.requirePhone(phone);
        if (role == Role.ADMIN) {
            throw new AuthenticationException("The admin password cannot be reset here.");
        }
        List<User> found = new ArrayList<>();
        for (User u : users.findByPhone(cleanPhone)) {
            if (u.getRole() == role && u.getName().trim().equalsIgnoreCase(cleanName)) {
                found.add(u);
            }
        }
        if (found.isEmpty()) {
            throw new AuthenticationException("No " + role.getDisplayName().toLowerCase()
                    + " account matches this name and mobile number.");
        }
        if (found.size() > 1) {
            throw new AuthenticationException("More than one account uses these details. Please contact the admin.");
        }
        return found.get(0);
    }

    /** Forgot password, step 2 (and the admin's reset): sets a new password without the old one. */
    public User resetPassword(String userId, String newPassword, String confirm) throws InvalidInputException {
        User user = findUser(userId);
        if (user == null) {
            throw new InvalidInputException("User", "This account no longer exists.");
        }
        Validator.requirePassword(newPassword, confirm);
        user.resetPassword(newPassword);
        return users.save(user);
    }

    // ---- admin panel

    @Transactional(readOnly = true)
    public List<Client> getAllClients() {
        return users.findAllClients();
    }

    @Transactional(readOnly = true)
    public List<LegalIssue> getAllIssues() {
        return issues.findAllByOrderByCreatedAtDesc();
    }

    @Transactional(readOnly = true)
    public List<ConsultationRequest> getAllRequests() {
        return requests.findAllByOrderByCreatedAtDesc();
    }

    @Transactional(readOnly = true)
    public long countAllRequests(RequestStatus status) {
        return status == null ? requests.count() : requests.countByStatus(status);
    }

    @Transactional(readOnly = true)
    public long countAllIssues() {
        return issues.count();
    }

    /** Deletes a client or lawyer together with their issues and consultation requests. */
    public User deleteUser(String userId) throws InvalidInputException {
        User user = findUser(userId);
        if (user == null) {
            throw new InvalidInputException("User", "No account with ID " + userId + ".");
        }
        if (user instanceof Admin) {
            throw new InvalidInputException("User", "An admin account cannot be deleted.");
        }
        if (user instanceof Client) {
            requests.deleteByClient((Client) user);
            issues.deleteByClient((Client) user);
        } else if (user instanceof Lawyer) {
            requests.deleteByLawyer((Lawyer) user);
            cases.deleteByLawyer((Lawyer) user);
        }
        users.delete(user);
        return user;
    }

    /** The admin account (admin@pakconnect.pk, password admin123), if there is none yet. */
    public void createAdminIfMissing() {
        if (users.countAdmins() > 0) {
            return;
        }
        String email = "admin@pakconnect.pk";
        if (users.existsByEmailIgnoreCase(email)) {
            LOG.warn("No admin was created: the email {} is used by another account.", email);
            return;
        }
        users.save(new Admin(nextId("A-", users::existsById), "Site Admin", email, "admin123",
                "03000000000", "Islamabad"));
        LOG.info("Created the admin account {} (password admin123)", email);
    }

    // ---- lawyers

    @Transactional(readOnly = true)
    public List<Lawyer> getAllLawyers() {
        return users.findAllLawyers();
    }

    /** Lawyers filtered by specialization and city (null means any), available ones first. */
    @Transactional(readOnly = true)
    public List<Lawyer> searchLawyers(Specialization specialization, String city, boolean availableOnly) {
        List<Lawyer> result = new ArrayList<>();
        for (Lawyer l : users.findAllLawyers()) {
            if ((specialization == null || l.getSpecialization() == specialization)
                    && (city == null || city.isEmpty() || l.getCity().equalsIgnoreCase(city))
                    && (!availableOnly || l.isAvailable())) {
                result.add(l);
            }
        }
        result.sort((a, b) -> Boolean.compare(b.isAvailable(), a.isAvailable()));
        return result;
    }

    @Transactional(readOnly = true)
    public List<String> getLawyerCities() {
        Set<String> cities = new TreeSet<>();
        for (Lawyer l : users.findAllLawyers()) {
            cities.add(l.getCity());
        }
        return new ArrayList<>(cities);
    }

    public void setLawyerAvailability(Lawyer lawyer, boolean available) {
        lawyer.setAvailable(available);
        users.save(lawyer);
    }

    @Transactional(readOnly = true)
    public long countClients() {
        return users.countClients();
    }

    // ---- legal issues

    /** Validates and stores a new issue with the articles and steps the matcher found. */
    public LegalIssue saveIssue(Client client, String title, String description,
                                List<ConstitutionArticle> matchedArticles, List<String> nextSteps)
            throws InvalidInputException {
        String cleanTitle = Validator.requireLength("Issue title", title, 5, 100);
        String cleanDescription = Validator.requireLength("Issue description", description, 15, 3000);
        LegalIssue issue = new LegalIssue(nextId("ISS-", issues::existsById), client, cleanTitle, cleanDescription);
        List<String> numbers = new ArrayList<>();
        for (ConstitutionArticle a : matchedArticles) {
            numbers.add(a.getArticleNumber());
        }
        issue.setMatchedArticleNumbers(numbers);
        issue.setSuggestedNextSteps(nextSteps);
        issue = issues.save(issue);
        client.addIssue(issue);
        return issue;
    }

    @Transactional(readOnly = true)
    public List<LegalIssue> getIssuesByClient(Client client) {
        return issues.findByClientOrderByCreatedAtDesc(client);
    }

    /** One of the client's own issues, or null. */
    @Transactional(readOnly = true)
    public LegalIssue findIssueForClient(Client client, String issueId) {
        if (issueId == null || issueId.isEmpty()) {
            return null;
        }
        LegalIssue issue = issues.findById(issueId).orElse(null);
        return issue != null && issue.getClientId().equals(client.getUserId()) ? issue : null;
    }

    public void closeIssue(Client client, String issueId) throws InvalidInputException {
        LegalIssue issue = findIssueForClient(client, issueId);
        if (issue == null) {
            throw new InvalidInputException("Issue", "Please select one of your own issues.");
        }
        if (issue.getStatus() == IssueStatus.CLOSED) {
            throw new InvalidInputException("Issue", "This issue is already closed.");
        }
        issue.setStatus(IssueStatus.CLOSED);
        issues.save(issue);
    }

    // ---- consultation requests

    public ConsultationRequest saveRequest(Client client, String lawyerId, String issueId, String message)
            throws InvalidInputException {
        User user = findUser(lawyerId);
        if (!(user instanceof Lawyer)) {
            throw new InvalidInputException("Lawyer", "Please select a lawyer.");
        }
        Lawyer lawyer = (Lawyer) user;
        if (!lawyer.isAvailable()) {
            throw new InvalidInputException("Lawyer", "Adv. " + lawyer.getName() + " is not accepting new clients right now.");
        }
        LegalIssue issue = null;
        if (issueId != null && !issueId.isEmpty()) {
            issue = findIssueForClient(client, issueId);
            if (issue == null) {
                throw new InvalidInputException("Issue", "You can only link one of your own issues.");
            }
            if (issue.getStatus() == IssueStatus.CLOSED) {
                throw new InvalidInputException("Issue", "This issue is closed. Choose an open issue or a general enquiry.");
            }
        }
        String cleanMessage = Validator.requireLength("Message", message, 10, MAX_MESSAGE_LENGTH);
        if (requests.existsByClientAndLawyerAndStatus(client, lawyer, RequestStatus.PENDING)) {
            throw new InvalidInputException("Lawyer", "You already have a pending request with Adv. " + lawyer.getName()
                    + ". Please wait for the reply.");
        }
        ConsultationRequest request = new ConsultationRequest(nextId("REQ-", requests::existsById), client, lawyer,
                issue, cleanMessage);
        if (issue != null && issue.getStatus() == IssueStatus.OPEN) {
            issue.setStatus(IssueStatus.REFERRED);
            issues.save(issue);
        }
        return requests.save(request);
    }

    @Transactional(readOnly = true)
    public List<ConsultationRequest> getRequestsForClient(Client client) {
        return requests.findByClientOrderByCreatedAtDesc(client);
    }

    /** The lawyer's requests, newest first. status null means all. */
    @Transactional(readOnly = true)
    public List<ConsultationRequest> getRequestsForLawyer(Lawyer lawyer, RequestStatus status) {
        return status == null ? requests.findByLawyerOrderByCreatedAtDesc(lawyer)
                : requests.findByLawyerAndStatusOrderByCreatedAtDesc(lawyer, status);
    }

    @Transactional(readOnly = true)
    public long countRequests(Lawyer lawyer, RequestStatus status) {
        return requests.countByLawyerAndStatus(lawyer, status);
    }

    /** The lawyer accepts or declines one of their own pending requests. */
    public ConsultationRequest updateRequestStatus(Lawyer lawyer, String requestId, String decision, String response)
            throws InvalidInputException {
        ConsultationRequest request = requestId == null ? null : requests.findById(requestId).orElse(null);
        if (request == null || !request.getLawyerId().equals(lawyer.getUserId())) {
            throw new InvalidInputException("Request", "Please select one of your own requests.");
        }
        if (request.getStatus() != RequestStatus.PENDING) {
            throw new InvalidInputException("Request", "This request has already been "
                    + request.getStatus().getDisplayName().toLowerCase(Locale.ROOT) + ".");
        }
        RequestStatus newStatus;
        try {
            newStatus = RequestStatus.valueOf(decision);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new InvalidInputException("Decision", "Please choose Accept or Decline.", e);
        }
        String cleanResponse = response == null ? "" : response.trim();
        if (cleanResponse.length() > MAX_MESSAGE_LENGTH) {
            throw new InvalidInputException("Response", "Response must be at most " + MAX_MESSAGE_LENGTH + " characters.");
        }
        try {
            request.respond(newStatus, cleanResponse);
        } catch (IllegalArgumentException e) {
            throw new InvalidInputException("Decision", e.getMessage(), e);
        }
        return requests.save(request);
    }

    // ---- lawyers' case records

    /**
     * Adds a completed case to the lawyer's record, or edits one of the lawyer's own cases
     * when caseId is given. All fields are checked first.
     */
    public CaseRecord saveCase(Lawyer lawyer, String caseId, String title, String caseType, String caseNumber,
                               String courtName, String city, String year, String side, String result,
                               String description) throws InvalidInputException {
        String cleanTitle = Validator.requireLength("Case title", title, 5, 100);
        Specialization type = Validator.parseSpecialization(caseType);
        String cleanNumber = caseNumber == null ? "" : caseNumber.trim();
        if (cleanNumber.length() > 40) {
            throw new InvalidInputException("Case number", "Case number can have at most 40 characters.");
        }
        String cleanCourt = Validator.requireLength("Court", courtName, 3, 100);
        String cleanCity = Validator.requireLength("City", city, 2, 40);
        int cleanYear = Validator.parseCaseYear(year);
        CaseSide cleanSide = Validator.parseEnum(CaseSide.class, "Side represented", side);
        CaseResult cleanResult = Validator.parseEnum(CaseResult.class, "Result", result);
        String cleanDescription = Validator.requireLength("Case details", description, 10, 2000);

        CaseRecord record;
        if (caseId == null || caseId.trim().isEmpty()) {
            record = new CaseRecord(nextId("CASE-", cases::existsById), lawyer);
        } else {
            record = findCaseOfLawyer(lawyer, caseId);
        }
        record.setDetails(cleanTitle, type, cleanNumber, cleanCourt, cleanCity, cleanYear, cleanSide, cleanResult,
                cleanDescription);
        return cases.save(record);
    }

    /** One of the lawyer's own cases; a lawyer can never open or change another lawyer's case. */
    @Transactional(readOnly = true)
    public CaseRecord findCaseOfLawyer(Lawyer lawyer, String caseId) throws InvalidInputException {
        CaseRecord record = caseId == null ? null : cases.findById(caseId.trim()).orElse(null);
        if (record == null || !record.getLawyer().getUserId().equals(lawyer.getUserId())) {
            throw new InvalidInputException("Case", "Case " + caseId + " was not found in your case record.");
        }
        return record;
    }

    public void deleteCase(Lawyer lawyer, String caseId) throws InvalidInputException {
        cases.delete(findCaseOfLawyer(lawyer, caseId));
    }

    /** A lawyer's cases, the most recent year first. */
    @Transactional(readOnly = true)
    public List<CaseRecord> getCasesForLawyer(Lawyer lawyer) {
        return cases.findByLawyerOrderByYearDecidedDescAddedAtDesc(lawyer);
    }

    @Transactional(readOnly = true)
    public CaseStats getCaseStats(Lawyer lawyer) {
        CaseStats stats = new CaseStats();
        for (CaseRecord c : getCasesForLawyer(lawyer)) {
            stats.add(c.getResult());
        }
        return stats;
    }

    /** Case totals of every lawyer, by lawyer ID (lawyers without cases get empty totals). */
    @Transactional(readOnly = true)
    public Map<String, CaseStats> getCaseStatsByLawyer() {
        Map<String, CaseStats> map = new HashMap<>();
        for (Lawyer l : users.findAllLawyers()) {
            map.put(l.getUserId(), new CaseStats());
        }
        for (CaseRecord c : cases.findAll()) {
            map.computeIfAbsent(c.getLawyer().getUserId(), k -> new CaseStats()).add(c.getResult());
        }
        return map;
    }

    /** Three example cases for each demo lawyer, so clients can see what a case record looks like. */
    public void createDemoCasesIfEmpty() {
        if (cases.count() > 0) {
            return;
        }
        int added = 0;
        for (Lawyer l : users.findAllLawyers()) {
            if (!l.getEmail().endsWith("@demo.pk")) {
                continue;
            }
            String[][] list = DemoCases.FOR.get(l.getSpecialization());
            for (int i = 0; list != null && i < list.length; i++) {
                String[] d = list[i];
                CaseRecord r = new CaseRecord(nextId("CASE-", cases::existsById), l);
                r.setDetails(d[0], l.getSpecialization(), d[1] + " " + (115 + 37 * added % 900) + "/" + (2024 - i), d[2].replace("{city}", l.getCity()),
                        l.getCity(), 2024 - i, CaseSide.valueOf(d[3]), CaseResult.valueOf(d[4]), d[5]);
                cases.save(r);
                added++;
            }
        }
        if (added > 0) {
            LOG.info("Added {} example cases to the demo lawyers' case records", added);
        }
    }

    // ---- demo data and ids

    /** A demo client and ten demo lawyers (password demo123), only when there are no users yet. */
    public void createDemoAccountsIfEmpty() {
        if (users.count() > 0) {
            return;
        }
        users.save(new Client("C-1001", "Demo Client", "client@demo.pk", "demo123", "03001234567", "Lahore"));
        Object[][] lawyers = {
                {"Ayesha Siddiqui", Specialization.CONSTITUTIONAL, "Islamabad", 12},
                {"Bilal Ahmed", Specialization.CRIMINAL, "Lahore", 9},
                {"Kamran Iqbal", Specialization.CRIMINAL, "Karachi", 15},
                {"Sana Malik", Specialization.FAMILY, "Lahore", 7},
                {"Imran Qureshi", Specialization.PROPERTY, "Rawalpindi", 18},
                {"Farah Naz", Specialization.LABOUR, "Faisalabad", 6},
                {"Hamza Raza", Specialization.HUMAN_RIGHTS, "Peshawar", 10},
                {"Nadia Hussain", Specialization.SERVICE, "Islamabad", 11},
                {"Usman Tariq", Specialization.CORPORATE, "Karachi", 8},
                {"Zainab Shah", Specialization.CIVIL, "Multan", 14},
        };
        for (int i = 0; i < lawyers.length; i++) {
            Lawyer l = new Lawyer("L-" + (1001 + i), (String) lawyers[i][0], "lawyer" + (i + 1) + "@demo.pk", "demo123",
                    "0300" + (7654321 + i), (String) lawyers[i][2], "DEMO-" + (1001 + i),
                    (Specialization) lawyers[i][1], (Integer) lawyers[i][3]);
            l.setAvailable(i != lawyers.length - 1); // the last one shows how "not available" looks
            users.save(l);
        }
        LOG.info("Created the demo accounts (password demo123)");
    }

    /** Next free id such as C-1002 or ISS-1005. */
    private static String nextId(String prefix, Predicate<String> exists) {
        int n = 1001;
        while (exists.test(prefix + n)) {
            n++;
        }
        return prefix + n;
    }
}

// ---------------------------------------------------------------- ConstitutionMatcher

/**
 * Keyword matching engine. The problem text is split into normalised words, every article
 * scores itself on its keywords, and the best few (score 2 or more) are returned, ranked.
 */
class ConstitutionMatcher {
    static final int MIN_SCORE = 2;
    static final int MAX_RESULTS = 5;
    private static final int ARTICLES_FOR_STEPS = 3;
    private static final int MAX_STEPS = 6;

    /** Words a general question about rights is made of ("What are my basic rights?"). */
    private static final Set<String> GENERAL_WORDS = new HashSet<>(Arrays.asList(
            "right", "fundamental", "basic", "constitution", "constitutional", "citizen", "pakistan", "pakistani",
            "know", "tell", "list", "human", "legal", "law", "explain", "guarante", "guarantee", "give", "which",
            "every", "protect", "protection", "main", "important", "person", "people", "country", "state", "kind",
            "type", "anyone", "everyone", "information", "about", "according", "under"));

    /** Words too common to say that a step is about the same thing as the problem. */
    private static final Set<String> VAGUE_WORDS = new HashSet<>(Arrays.asList(
            "person", "people", "police", "held", "man", "men", "woman", "someone", "give", "take", "took", "taken",
            "make", "ask", "thing", "back", "open", "copy", "court", "law", "right", "write", "keep"));

    private static final List<String> GENERAL_STEPS = Arrays.asList(
            "Write down what happened with dates, names, places and any witnesses.",
            "Keep your documents, receipts, photos and messages safe, and make copies.",
            "Talk to a lawyer before you take any legal step. Some cases have strict time limits.");

    private final List<ConstitutionArticle> articles;

    ConstitutionMatcher(List<ConstitutionArticle> articles) {
        this.articles = new ArrayList<>(articles);
    }

    public List<ConstitutionArticle> getArticles() {
        return Collections.unmodifiableList(articles);
    }

    /** Ranked matches with their scores. */
    public List<MatchResult> matchWithScores(String issueText) {
        List<String> tokens = TextUtils.tokenize(issueText);
        List<MatchResult> results = new ArrayList<>();
        if (tokens.isEmpty()) {
            return results;
        }
        for (ConstitutionArticle article : articles) {
            int score = article.calculateMatchScore(tokens);
            if (score >= MIN_SCORE) {
                results.add(new MatchResult(article, score));
            }
        }
        results.sort((a, b) -> Integer.compare(b.getScore(), a.getScore())); // stable: ties keep article order
        return results.size() > MAX_RESULTS ? new ArrayList<>(results.subList(0, MAX_RESULTS)) : results;
    }

    /** Tokenizes the text, scores every article and returns the ranked list (best first). */
    public List<ConstitutionArticle> matchIssue(String issueText) {
        List<ConstitutionArticle> matched = new ArrayList<>();
        for (MatchResult r : matchWithScores(issueText)) {
            matched.add(r.getArticle());
        }
        return matched;
    }

    /** True for a general question such as "What are my rights?" that is not about one problem. */
    public boolean isGeneralQuestion(String text) {
        List<String> tokens = TextUtils.tokenize(text);
        if (tokens.isEmpty() || !(tokens.contains("right") || tokens.contains("constitution"))) {
            return false;
        }
        return GENERAL_WORDS.containsAll(tokens);
    }

    /** All next steps of the top articles, then the general steps. */
    public List<String> getNextStepsForArticles(List<ConstitutionArticle> matched) {
        return getNextSteps(matched, "");
    }

    /**
     * Steps picked to fit what the person wrote: only steps sharing a word with the problem are
     * kept, most related first. If none of the best article's steps fit, its first two are used.
     */
    public List<String> getNextSteps(List<ConstitutionArticle> matched, String issueText) {
        Set<String> words = new HashSet<>(TextUtils.tokenize(issueText));
        List<String> picked = new ArrayList<>();
        List<Integer> points = new ArrayList<>();
        for (int i = 0; i < matched.size() && i < ARTICLES_FOR_STEPS; i++) {
            List<String> articleSteps = matched.get(i).getNextSteps();
            for (String step : articleSteps) {
                if (picked.contains(step)) {
                    continue;
                }
                int shared = 0;
                for (String w : new HashSet<>(TextUtils.tokenize(step))) {
                    if (words.contains(w) && !VAGUE_WORDS.contains(w)) {
                        shared++;
                    }
                }
                if (words.isEmpty() || shared > 0) {
                    picked.add(step);
                    points.add(shared);
                }
            }
            if (i == 0 && picked.isEmpty()) {
                for (int k = 0; k < Math.min(2, articleSteps.size()); k++) {
                    picked.add(articleSteps.get(k));
                    points.add(0);
                }
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < picked.size(); i++) {
            order.add(i);
        }
        order.sort((x, y) -> points.get(y) - points.get(x));
        Set<String> steps = new LinkedHashSet<>();
        for (int i = 0; i < order.size() && (words.isEmpty() || i < MAX_STEPS); i++) {
            steps.add(picked.get(order.get(i)));
        }
        steps.addAll(GENERAL_STEPS);
        return new ArrayList<>(steps);
    }

    /** Areas of law for the matched articles, most relevant first (constitutional if none). */
    public Set<Specialization> getRelevantSpecializations(List<ConstitutionArticle> matched) {
        Set<Specialization> specs = new LinkedHashSet<>();
        for (ConstitutionArticle a : matched) {
            specs.add(a.getCategory());
        }
        if (specs.isEmpty()) {
            specs.add(Specialization.CONSTITUTIONAL);
        }
        return specs;
    }

    /** Quick Constitution Lookup: by number ("9", "25A", "Article 10A") or by any word. */
    public List<ConstitutionArticle> search(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return getArticles();
        }
        List<ConstitutionArticle> found = new ArrayList<>();
        boolean byNumber = q.matches("(art(icle)?\\.?\\s*)?\\d+[a-z]*");
        String wanted = q.replaceAll("^\\D+", "");
        // a word search matches whole words from their start: "election" does not find "selection"
        Pattern word = Pattern.compile("\\b" + Pattern.quote(q));
        for (ConstitutionArticle a : articles) {
            String number = a.getArticleNumber().toLowerCase(Locale.ROOT);
            boolean hit = byNumber
                    ? number.equals("article " + wanted) || number.matches("article " + wanted + "[a-z]*")
                    : word.matcher((a.getTitle() + " " + a.getSummary() + " " + String.join(" ", a.getKeywords())
                    + " " + a.getOfficialText()).toLowerCase(Locale.ROOT)).find();
            if (hit) {
                found.add(a);
            }
        }
        return found;
    }

    public ConstitutionArticle findByNumber(String articleNumber) {
        for (ConstitutionArticle a : articles) {
            if (a.getArticleNumber().equalsIgnoreCase(articleNumber)) {
                return a;
            }
        }
        return null;
    }

    /** The Fundamental Rights (Articles 8 to 28) in the dataset, for "What are my rights?". */
    public List<ConstitutionArticle> getFundamentalRights() {
        List<ConstitutionArticle> list = new ArrayList<>();
        for (ConstitutionArticle a : articles) {
            String digits = a.getArticleNumber().replaceAll("\\D", "");
            if (!digits.isEmpty()) {
                int n = Integer.parseInt(digits);
                if (n >= 8 && n <= 28) {
                    list.add(a);
                }
            }
        }
        return list;
    }
}

// ---------------------------------------------------------------- helpers

/** Reads constitution_articles.csv: comma-separated, quoted fields may hold commas and line breaks. */
final class CsvFile {
    static final String LIST_SEPARATOR = "\\|";

    private CsvFile() {
    }

    /** Columns: articleNumber, title, part, category, summary, keywords, nextSteps, officialText. */
    static List<ConstitutionArticle> readArticles(BufferedReader reader) throws IOException {
        List<List<String>> rows = readRecords(reader);
        List<ConstitutionArticle> articles = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) { // row 0 is the header
            List<String> r = rows.get(i);
            if (r.size() == 1 && r.get(0).trim().isEmpty()) {
                continue; // blank line
            }
            if (r.size() < 8) {
                throw new IllegalArgumentException("line " + (i + 1) + " has " + r.size() + " columns instead of 8");
            }
            Specialization category;
            try {
                category = Specialization.valueOf(r.get(3).trim());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("line " + (i + 1) + ": unknown category " + r.get(3), e);
            }
            articles.add(new ConstitutionArticle(r.get(0).trim(), r.get(1).trim(), r.get(2).trim(), category,
                    r.get(4).trim(), splitList(r.get(5)), splitList(r.get(6)), r.get(7).trim()));
        }
        if (articles.isEmpty()) {
            throw new IllegalArgumentException("the file has no articles");
        }
        return articles;
    }

    private static List<String> splitList(String text) {
        List<String> list = new ArrayList<>();
        for (String s : text.split(LIST_SEPARATOR)) {
            if (!s.trim().isEmpty()) {
                list.add(s.trim());
            }
        }
        return list;
    }

    /** Splits the whole file into records of fields. */
    static List<List<String>> readRecords(Reader reader) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        int c;
        while ((c = reader.read()) != -1) {
            char ch = (char) c;
            if (quoted) {
                if (ch == '"') {
                    reader.mark(1);
                    int next = reader.read();
                    if (next == '"') {
                        field.append('"'); // "" inside quotes is one "
                    } else {
                        quoted = false;
                        if (next != -1) {
                            reader.reset();
                        }
                    }
                } else {
                    field.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (ch == '\n') {
                row.add(field.toString());
                field.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else if (ch != '\r') {
                field.append(ch);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        if (quoted) {
            throw new IllegalArgumentException("a quoted field is not closed");
        }
        return rows;
    }
}

/**
 * Splits text into simple lower-case words for keyword matching. Words that mean the same
 * thing become one word, so "pistol", "gun" and "gunpoint" all match "weapon".
 */
final class TextUtils {
    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "a", "an", "the", "and", "or", "but", "if", "of", "to", "in", "on", "at", "by", "for",
            "with", "from", "is", "are", "was", "were", "be", "been", "being", "am", "i", "me", "my",
            "mine", "we", "us", "our", "you", "your", "he", "him", "his", "she", "her", "they", "them",
            "their", "it", "its", "this", "that", "these", "those", "has", "have", "had", "do", "does",
            "did", "not", "no", "so", "as", "than", "then", "there", "here", "what", "which", "who",
            "whom", "when", "where", "why", "how", "can", "could", "should", "would", "will", "shall",
            "may", "might", "must", "also", "very", "just", "about", "into", "over", "after", "before",
            "because", "without", "any", "all", "some", "up", "out", "get", "got", "even", "please",
            "want", "now", "two", "three", "days", "day", "since", "still"));

    /** Short phrases that mean one thing, replaced before the text is split into words. */
    private static final String[][] PHRASES = {
            {"fired at", "shooting"}, {"fire at", "shooting"}, {"opened fire", "shooting"}, {"shot at", "shooting"},
            {"fired me", "dismissed"}, {"fired from", "dismissed from"}, {"got fired", "dismissed"},
            {"was fired", "dismissed"}, {"been fired", "dismissed"},
            {"set fire", "arson"}, {"set on fire", "arson"},
            {"broke into", "trespass"}, {"broke in", "trespass"}, {"break in", "trespass"}, {"break into", "trespass"},
            {"broken into", "trespass"}, {"came in", "trespass"}, {"came into", "trespass"},
            {"entered my house", "trespass"}, {"entered our house", "trespass"}, {"entered my home", "trespass"},
            {"entered our home", "trespass"}, {"jumped the wall", "trespass"}, {"forced entry", "trespass"},
            {"took by force", "forcibly took"}, {"taken by force", "forcibly taken"}, {"by force", "forcibly"},
            {"threw my things out", "evict"}, {"threw us out", "evict"}, {"thrown out", "evict"},
            {"kicked out", "evict"}, {"changed the lock", "evict"}, {"changed the locks", "evict"},
            {"police took", "police arrest"}, {"police picked up", "police arrest"},
            {"taken by police", "police arrest"}, {"taken away by police", "police arrest"},
            {"police have taken", "police arrest"},
            {"don t know where", "missing"}, {"do not know where", "missing"}, {"no news of", "missing"},
            {"not returning", "unpaid"}, {"not paying", "unpaid"}, {"did not return", "unpaid"},
            {"didn t return", "unpaid"}, {"refuses to pay", "unpaid"}, {"not paid", "unpaid"},
    };

    private static final Map<String, String> SYNONYMS = new HashMap<>();

    private static void same(String meaning, String... words) {
        for (String w : words) {
            SYNONYMS.put(w, meaning);
        }
    }

    static {
        same("weapon", "gun", "guns", "pistol", "pistols", "gunpoint", "rifle", "kalashnikov", "weapons", "armed",
                "knife", "knifepoint", "dagger", "firearm", "firearms", "revolver", "gunman", "gunmen");
        same("robbery", "rob", "robbed", "robbing", "robber", "robbers", "snatch", "snatched", "snatching", "snatcher",
                "snatchers", "steal", "stole", "stolen", "stealing", "theft", "thief", "thieves", "loot", "looted",
                "looting", "dacoit", "dacoits", "dacoity", "mugged", "mugging", "burglary", "burglar", "burglars",
                "burgled", "carjack", "carjacked");
        same("trespass", "trespassed", "trespassing", "intruder", "intruders", "intrusion", "trespasser");
        same("shooting", "shot", "shoot", "firing", "bullet", "bullets");
        same("assault", "beat", "beaten", "beating", "beats", "hit", "hits", "hitting", "slap", "slapped",
                "attack", "attacks", "punch", "punched", "kick", "kicked", "attacked", "assaulted", "injured", "injury",
                "injuries", "wounded", "hurt", "tortures", "tortured");
        same("harassment", "harass", "harasses", "harassed", "harassing", "touches", "touched", "touching",
                "groped", "stalking", "stalker", "stalks", "teasing");
        same("kidnap", "kidnapped", "kidnapping", "kidnapper", "kidnappers", "abduct", "abducted", "abduction",
                "abductor");
        same("arson", "burned", "burnt", "burning", "torched");
        same("evict", "evicted", "eviction", "evicting");
        same("qabza", "occupied", "occupy", "grab", "grabbed", "grabbing", "encroachment", "encroached");
        same("fraud", "cheat", "cheated", "cheating", "scam", "scammed", "scammer", "deceived", "swindled",
                "fraudster", "fake");
        same("loan", "loans", "borrowed", "lent", "lend", "debt", "udhar");
        same("vehicle", "car", "cars", "motorbike", "motorcycle", "bike", "rickshaw", "van", "truck");
        same("religion", "christian", "hindu", "sikh", "ahmadi", "shia", "sunni", "minority", "religious", "faith");
        same("child", "children", "kids", "kid", "minor", "minors", "boy", "boys", "son", "daughter");
        same("work", "workplace", "office");
        same("dismissed", "sacked", "terminated", "termination", "dismissal", "laid");
        same("threat", "threats", "threatened", "threatening", "threaten", "blackmailing", "intimidated");
        same("kill", "killed", "killing", "murdered");
    }

    private TextUtils() {
    }

    /** "The police ARRESTED my brothers!" becomes [police, arrest, brother]. */
    static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null) {
            return tokens;
        }
        String cleaned = " " + text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        for (String[] p : PHRASES) {
            cleaned = cleaned.replace(" " + p[0] + " ", " " + p[1] + " ");
        }
        cleaned = cleaned.trim();
        if (cleaned.isEmpty()) {
            return tokens;
        }
        for (String word : cleaned.split("\\s+")) {
            if (word.length() >= 2 && !STOP_WORDS.contains(word)) {
                tokens.add(normalize(word));
            }
        }
        return tokens;
    }

    /** One word for one idea: "pistol" and "gunpoint" both become "weapon". */
    static String normalize(String word) {
        String same = SYNONYMS.get(word);
        if (same != null) {
            return same;
        }
        String stemmed = stem(word);
        same = SYNONYMS.get(stemmed);
        return same != null ? same : stemmed;
    }

    /** Rough stemming: arrested becomes arrest, plots becomes plot. */
    static String stem(String word) {
        int n = word.length();
        if (n > 4 && word.endsWith("ies")) {
            return word.substring(0, n - 3) + "y";
        }
        if (n > 5 && word.endsWith("ing")) {
            return word.substring(0, n - 3);
        }
        if (n > 5 && word.endsWith("ed")) {
            return word.substring(0, n - 2);
        }
        if (n > 3 && word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") && !word.endsWith("is")) {
            return word.substring(0, n - 1);
        }
        return word;
    }
}

/** Checks form fields. Throws InvalidInputException with a message the user can read. */
final class Validator {
    private static final Pattern NAME = Pattern.compile("^[A-Za-z][A-Za-z .'-]{2,59}$");
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    /** Pakistani mobile numbers: 03XXXXXXXXX or +923XXXXXXXXX. */
    private static final Pattern PHONE = Pattern.compile("^(03\\d{9}|\\+923\\d{9})$");
    private static final Pattern BAR_ID = Pattern.compile("^[A-Z0-9][A-Z0-9/-]{3,19}$");
    static final int MIN_PASSWORD_LENGTH = 6;
    static final int MAX_EXPERIENCE_YEARS = 70;

    private Validator() {
    }

    static String requireNonBlank(String field, String value) throws InvalidInputException {
        if (value == null || value.trim().isEmpty()) {
            throw new InvalidInputException(field, field + " cannot be empty.");
        }
        return value.trim();
    }

    static String requireLength(String field, String value, int min, int max) throws InvalidInputException {
        String v = requireNonBlank(field, value);
        if (v.length() < min) {
            throw new InvalidInputException(field, field + " must be at least " + min + " characters.");
        }
        if (v.length() > max) {
            throw new InvalidInputException(field, field + " must be at most " + max + " characters.");
        }
        return v;
    }

    static String requireName(String value) throws InvalidInputException {
        String v = requireNonBlank("Full name", value).replaceAll("\\s+", " ");
        if (!NAME.matcher(v).matches()) {
            throw new InvalidInputException("Full name",
                    "Name should be 3 to 60 letters. Spaces, dots, apostrophes and hyphens are fine.");
        }
        return v;
    }

    static String requireEmail(String value) throws InvalidInputException {
        String v = requireNonBlank("Email", value).toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(v).matches()) {
            throw new InvalidInputException("Email", "Please enter a valid email address, e.g. name@example.com.");
        }
        return v;
    }

    static String requirePhone(String value) throws InvalidInputException {
        String v = requireNonBlank("Phone", value).replaceAll("[\\s-]", "");
        if (!PHONE.matcher(v).matches()) {
            throw new InvalidInputException("Phone",
                    "Please enter a Pakistani mobile number, e.g. 03001234567 or +923001234567.");
        }
        return v;
    }

    static void requirePassword(String password, String confirm) throws InvalidInputException {
        if (password == null || password.isEmpty()) {
            throw new InvalidInputException("Password", "Password cannot be empty.");
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new InvalidInputException("Password", "Password must be at least " + MIN_PASSWORD_LENGTH + " characters.");
        }
        if (!password.matches(".*[A-Za-z].*") || !password.matches(".*\\d.*")) {
            throw new InvalidInputException("Password", "Password must contain at least one letter and one digit.");
        }
        if (!password.equals(confirm)) {
            throw new InvalidInputException("Confirm password", "The two passwords do not match.");
        }
    }

    static String requireBarCouncilId(String value) throws InvalidInputException {
        String v = requireNonBlank("Bar Council ID", value).toUpperCase(Locale.ROOT);
        if (!BAR_ID.matcher(v).matches()) {
            throw new InvalidInputException("Bar Council ID",
                    "Bar Council ID should be 4 to 20 characters (letters, numbers, - or /).");
        }
        return v;
    }

    static Specialization parseSpecialization(String name) throws InvalidInputException {
        try {
            return Specialization.valueOf(requireNonBlank("Specialization", name));
        } catch (IllegalArgumentException e) {
            throw new InvalidInputException("Specialization", "Please choose a specialization.", e);
        }
    }

    /** Turns the experience box into a number, e.g. "5" becomes 5. */
    static int parseExperienceYears(String text) throws InvalidInputException {
        String v = requireNonBlank("Experience (years)", text);
        int years;
        try {
            years = Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new InvalidInputException("Experience (years)", "Experience must be a whole number of years, e.g. 5.", e);
        }
        if (years < 0 || years > MAX_EXPERIENCE_YEARS) {
            throw new InvalidInputException("Experience (years)",
                    "Experience must be between 0 and " + MAX_EXPERIENCE_YEARS + " years.");
        }
        return years;
    }

    /** The year a case was decided: a number from 1950 to this year. */
    static int parseCaseYear(String text) throws InvalidInputException {
        String v = requireNonBlank("Year", text);
        int year;
        try {
            year = Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new InvalidInputException("Year", "Year must be a number, e.g. 2023.", e);
        }
        int now = java.time.Year.now().getValue();
        if (year < 1950 || year > now) {
            throw new InvalidInputException("Year", "Year must be between 1950 and " + now + ".");
        }
        return year;
    }

    /** One value of a drop-down list, e.g. the result of a case. */
    static <E extends Enum<E>> E parseEnum(Class<E> type, String field, String name) throws InvalidInputException {
        try {
            return Enum.valueOf(type, requireNonBlank(field, name));
        } catch (IllegalArgumentException e) {
            throw new InvalidInputException(field, "Please choose the " + field.toLowerCase(Locale.ROOT) + ".", e);
        }
    }
}

/** Example cases for the demo lawyers: {title, case number prefix, court, side, result, details}. Fictional. */
final class DemoCases {
    static final Map<Specialization, String[][]> FOR = new HashMap<>();

    private DemoCases() {
    }

    static {
        FOR.put(Specialization.CONSTITUTIONAL, new String[][]{
                {"Writ against illegal demolition of shops", "W.P.", "Islamabad High Court", "PETITIONER", "WON",
                        "Represented shopkeepers whose shops were sealed and demolished without notice. The Court held the action was without lawful authority under Article 4 and ordered compensation."},
                {"Petition for restoration of pension", "W.P.", "Islamabad High Court", "PETITIONER", "WON",
                        "A retired teacher's pension was stopped without a hearing. The Court directed the department to restore it with arrears within 30 days."},
                {"Challenge to cancellation of a licence", "W.P.", "Islamabad High Court", "PETITIONER", "DISMISSED",
                        "Challenged the cancellation of a business licence. The petition was dismissed because an appeal under the licensing law had not been used first."}});
        FOR.put(Specialization.CRIMINAL, new String[][]{
                {"Bail after arrest in a theft case", "Crl. Misc.", "Sessions Court {city}", "ACCUSED", "WON",
                        "The accused was arrested on a theft FIR without recovery. Post-arrest bail was granted as the case needed further inquiry."},
                {"Defence in a murder trial", "Sessions Case", "Sessions Court {city}", "ACCUSED", "WON",
                        "Defended an accused in a murder trial. The accused was acquitted because the eyewitnesses contradicted each other and the recovery was doubtful."},
                {"Complainant's side in a robbery case", "Sessions Case", "Sessions Court {city}", "COMPLAINANT", "LOST",
                        "Appeared for the victim of a robbery. The accused were acquitted for lack of identification evidence."}});
        FOR.put(Specialization.CIVIL, new String[][]{
                {"Recovery of money under a loan agreement", "Civil Suit", "Civil Court {city}", "PETITIONER", "WON",
                        "Suit for recovery of Rs. 1.5 million lent under a written agreement. Decreed with costs."},
                {"Specific performance of a sale agreement", "Civil Suit", "Civil Court {city}", "RESPONDENT", "SETTLED",
                        "Defended a seller in a suit for specific performance. The parties settled and the earnest money was returned."},
                {"Damages for defamation", "Civil Suit", "Civil Court {city}", "PETITIONER", "LOST",
                        "Claimed damages for defamatory social media posts. The suit was dismissed as publication could not be proved."}});
        FOR.put(Specialization.FAMILY, new String[][]{
                {"Maintenance for wife and two children", "Family Suit", "Family Court {city}", "PETITIONER", "WON",
                        "Suit for maintenance after the husband left the home. Monthly maintenance was fixed for the wife and children."},
                {"Custody of a minor child", "Guardian Petition", "Guardian Court {city}", "PETITIONER", "SETTLED",
                        "Mother sought custody of her daughter. A compromise gave custody to the mother with visiting rights to the father."},
                {"Dissolution of marriage by khula", "Family Suit", "Family Court {city}", "PETITIONER", "WON",
                        "Represented a wife seeking khula. The marriage was dissolved and dower issues decided."}});
        FOR.put(Specialization.PROPERTY, new String[][]{
                {"Possession of an illegally occupied plot", "Civil Suit", "Civil Court {city}", "PETITIONER", "WON",
                        "Plot occupied by a land grabber. The Court ordered possession to be handed back and the illegal structure removed."},
                {"Correction of mutation in revenue record", "Revenue Appeal", "Board of Revenue, Punjab", "PETITIONER", "WON",
                        "A fraudulent mutation had transferred inherited land. The mutation was cancelled on appeal."},
                {"Partition of inherited house", "Civil Suit", "Civil Court {city}", "RESPONDENT", "SETTLED",
                        "Defended one of the legal heirs in a partition suit. The house was sold and the price divided by shares."}});
        FOR.put(Specialization.LABOUR, new String[][]{
                {"Unpaid wages of factory workers", "Labour Case", "Labour Court {city}", "PETITIONER", "WON",
                        "Twelve workers were not paid for three months. The Labour Court ordered payment of all wages."},
                {"Wrongful termination of a supervisor", "Grievance Petition", "Labour Court {city}", "PETITIONER", "WON",
                        "A supervisor was dismissed without a charge sheet. Reinstatement with back benefits was ordered."},
                {"Claim for gratuity", "Labour Case", "Labour Court {city}", "PETITIONER", "SETTLED",
                        "Gratuity was refused after 15 years of service. The employer paid the full amount in a settlement."}});
        FOR.put(Specialization.HUMAN_RIGHTS, new String[][]{
                {"Recovery of a detained person (habeas corpus)", "Crl. Misc.", "Peshawar High Court", "PETITIONER", "WON",
                        "A young man was held by police without being produced before a magistrate. The Court ordered his release."},
                {"Release of bonded labourers from a brick kiln", "Crl. Misc.", "Sessions Court {city}", "PETITIONER", "WON",
                        "A family was kept in debt bondage at a brick kiln. They were released and the debt declared void."},
                {"Access of a disabled student to an examination centre", "W.P.", "Peshawar High Court", "PETITIONER", "SETTLED",
                        "The board agreed to provide a ground-floor centre and a writer for the student."}});
        FOR.put(Specialization.SERVICE, new String[][]{
                {"Appeal against dismissal from service", "Service Appeal", "Federal Service Tribunal, Islamabad", "PETITIONER", "WON",
                        "A clerk was dismissed without a regular inquiry. The Tribunal set aside the dismissal and ordered a fresh inquiry."},
                {"Promotion withheld without reason", "Service Appeal", "Federal Service Tribunal, Islamabad", "PETITIONER", "WON",
                        "An officer was passed over for promotion despite good reports. The Tribunal directed reconsideration."},
                {"Transfer order challenged", "Service Appeal", "Federal Service Tribunal, Islamabad", "PETITIONER", "DISMISSED",
                        "Challenged a routine transfer. The appeal was dismissed as transfer is part of the terms of service."}});
        FOR.put(Specialization.CORPORATE, new String[][]{
                {"Recovery under a supply contract", "Commercial Suit", "Banking and Commercial Court {city}", "PETITIONER", "WON",
                        "A buyer did not pay for goods supplied. The court decreed the price with markup."},
                {"Dispute between company partners", "Company Petition", "Sindh High Court", "RESPONDENT", "SETTLED",
                        "Defended a company in a shareholders' dispute. Settled by buying out the minority shares."},
                {"Breach of a distribution agreement", "Commercial Suit", "Banking and Commercial Court {city}", "RESPONDENT", "LOST",
                        "Defended a distributor accused of breaching exclusivity. Damages were awarded against the client."}});
        FOR.put(Specialization.TAX, new String[][]{
                {"Appeal against an income tax assessment", "Tax Appeal", "Appellate Tribunal Inland Revenue, {city}", "PETITIONER", "WON",
                        "An amended assessment added unexplained income. The addition was deleted on appeal."},
                {"Sales tax refund claim", "Tax Appeal", "Appellate Tribunal Inland Revenue, {city}", "PETITIONER", "SETTLED",
                        "A refund was held back for two years. Part of it was released after reconciliation."},
                {"Penalty for late filing", "Tax Appeal", "Commissioner Inland Revenue (Appeals), {city}", "PETITIONER", "LOST",
                        "Challenged a penalty for late filing of a return. The penalty was upheld."}});
    }
}

/** Password hashing (PBKDF2, built into Java), so the database never holds real passwords. */
final class PasswordUtil {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ITERATIONS = 65_536;
    private static final int KEY_LENGTH_BITS = 256;

    private PasswordUtil() {
    }

    /** "salt:hash" for a new password. */
    static String hashForStorage(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        String saltText = Base64.getEncoder().encodeToString(salt);
        return saltText + ":" + hash(password, saltText);
    }

    /** Compares a typed password with a stored "salt:hash" in constant time. */
    static boolean matchesStored(String password, String stored) {
        int colon = stored == null ? -1 : stored.indexOf(':');
        if (colon < 0) {
            return false;
        }
        byte[] actual = hash(password, stored.substring(0, colon)).getBytes(StandardCharsets.UTF_8);
        byte[] expected = stored.substring(colon + 1).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(actual, expected);
    }

    private static String hash(String password, String salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), Base64.getDecoder().decode(salt),
                    ITERATIONS, KEY_LENGTH_BITS);
            byte[] hash = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return Base64.getEncoder().encodeToString(hash);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Password hashing is not available on this Java runtime", e);
        }
    }
}
