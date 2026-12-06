package pk.pakconnect;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/*
 * MODELS MODULE
 * All domain classes of the app: the User -> Client / Lawyer hierarchy, LegalIssue,
 * ConsultationRequest, ConstitutionArticle and the enums they use.
 * User, Client, Lawyer, LegalIssue and ConsultationRequest are JPA entities stored in the
 * H2 database; ConstitutionArticle is read from constitution_articles.csv.
 */

// ---------------------------------------------------------------- enums

/** The two kinds of account. Also stored as the "role" column of the users table. */
enum Role {
    CLIENT("Client"),
    LAWYER("Lawyer"),
    ADMIN("Admin");

    private final String displayName;

    Role(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}

/** Areas of law a lawyer works in; every article also names the area it belongs to. */
enum Specialization {
    CONSTITUTIONAL("Constitutional & Writ Law"),
    CRIMINAL("Criminal Law"),
    CIVIL("Civil Law"),
    FAMILY("Family Law"),
    PROPERTY("Property & Land Law"),
    LABOUR("Labour & Employment Law"),
    HUMAN_RIGHTS("Human Rights Law"),
    SERVICE("Service & Administrative Law"),
    CORPORATE("Corporate & Commercial Law"),
    TAX("Tax Law");

    private final String displayName;

    Specialization(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}

enum IssueStatus {
    OPEN("Open"),
    REFERRED("Referred to lawyer"),
    CLOSED("Closed");

    private final String displayName;

    IssueStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}

/** How a lawyer's completed case ended. */
enum CaseResult {
    WON("Won"),
    LOST("Lost"),
    SETTLED("Settled / Compromise"),
    DISMISSED("Dismissed"),
    WITHDRAWN("Withdrawn"),
    OTHER("Other");

    private final String displayName;

    CaseResult(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}

/** Whom the lawyer represented in a case. */
enum CaseSide {
    PETITIONER("Petitioner / Plaintiff / Appellant"),
    RESPONDENT("Respondent / Defendant"),
    COMPLAINANT("Complainant / Prosecution"),
    ACCUSED("Accused / Defence"),
    OTHER("Other");

    private final String displayName;

    CaseSide(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}

enum RequestStatus {
    PENDING("Pending"),
    ACCEPTED("Accepted"),
    DECLINED("Declined");

    private final String displayName;

    RequestStatus(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}

// ---------------------------------------------------------------- users (inheritance)

/**
 * Parent class of Client, Lawyer and Admin. Abstract: every account is one of the three.
 * Both are stored in one "users" table (single-table inheritance); the role column says which.
 */
@Entity
@Table(name = "users")
@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
@DiscriminatorColumn(name = "role")
abstract class User {

    @Id
    private String userId;

    @Column(nullable = false, length = 60)
    private String name;

    @Column(nullable = false, unique = true, length = 120)
    private String email;

    /** "salt:hash" (PBKDF2). The real password is never stored. */
    @Column(nullable = false, length = 200)
    private String password;

    @Column(nullable = false, length = 20)
    private String phone;

    /** Read-only copy of the discriminator column, so the role can be read like any attribute. */
    @Enumerated(EnumType.STRING)
    @Column(name = "role", insertable = false, updatable = false)
    private Role role;

    private LocalDateTime registeredAt;

    protected User() {
        // for JPA
    }

    protected User(String userId, String name, String email, String plainPassword, String phone, Role role) {
        this.userId = userId;
        this.name = name;
        this.email = email;
        this.password = PasswordUtil.hashForStorage(plainPassword);
        this.phone = phone;
        this.role = role;
        this.registeredAt = LocalDateTime.now();
    }

    public String getUserId() {
        return userId;
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public Role getRole() {
        return role;
    }

    public LocalDateTime getRegisteredAt() {
        return registeredAt;
    }

    /** Checks a typed password against the stored hash. */
    public boolean verifyPassword(String input) {
        return input != null && PasswordUtil.matchesStored(input, password);
    }

    /** Sets a new password without the old one (forgot password, or reset by the admin). */
    public void resetPassword(String newPassword) {
        this.password = PasswordUtil.hashForStorage(newPassword);
    }

    /** Changes the password if the current one is right. */
    public boolean changePassword(String currentPassword, String newPassword) {
        if (!verifyPassword(currentPassword)) {
            return false;
        }
        this.password = PasswordUtil.hashForStorage(newPassword);
        return true;
    }

    public abstract String getCity();

    public abstract void setCity(String city);

    /** Heading of the user's dashboard; each kind of user has its own (polymorphism). */
    public abstract String getDashboardTitle();

    /** Label/value pairs for the profile box; subclasses add their own details. */
    public Map<String, String> getProfileDetails() {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("User ID", userId);
        details.put("Name", name);
        details.put("Email", email);
        details.put("Phone", phone);
        details.put("City", getCity());
        details.put("Account type", role == null ? "" : role.getDisplayName());
        return details;
    }

    @Override
    public String toString() {
        return name + " (" + userId + ")";
    }
}

/** A person looking for legal guidance. Has 0..* legal issues. */
@Entity
@DiscriminatorValue("CLIENT")
class Client extends User {

    @Column(length = 40)
    private String city;

    @OneToMany(mappedBy = "client")
    @OrderBy("createdAt DESC")
    private List<LegalIssue> submittedIssues = new ArrayList<>();

    protected Client() {
        // for JPA
    }

    Client(String userId, String name, String email, String plainPassword, String phone, String city) {
        super(userId, name, email, plainPassword, phone, Role.CLIENT);
        this.city = city;
    }

    @Override
    public String getCity() {
        return city;
    }

    @Override
    public void setCity(String city) {
        this.city = city;
    }

    public void addIssue(LegalIssue issue) {
        if (issue != null && !submittedIssues.contains(issue)) {
            submittedIssues.add(0, issue);
        }
    }

    public List<LegalIssue> getSubmittedIssues() {
        return Collections.unmodifiableList(submittedIssues);
    }

    public int countIssuesWithStatus(IssueStatus status) {
        int n = 0;
        for (LegalIssue i : submittedIssues) {
            if (i.getStatus() == status) {
                n++;
            }
        }
        return n;
    }

    @Override
    public String getDashboardTitle() {
        return "Welcome, " + getName();
    }
}

/** The site administrator: sees all users, issues and requests, and manages accounts. */
@Entity
@DiscriminatorValue("ADMIN")
class Admin extends User {

    @Column(length = 40)
    private String city;

    protected Admin() {
        // for JPA
    }

    Admin(String userId, String name, String email, String plainPassword, String phone, String city) {
        super(userId, name, email, plainPassword, phone, Role.ADMIN);
        this.city = city;
    }

    @Override
    public String getCity() {
        return city;
    }

    @Override
    public void setCity(String city) {
        this.city = city;
    }

    @Override
    public String getDashboardTitle() {
        return "Admin Panel";
    }
}

/** A registered lawyer with a Bar Council ID and one area of law. */
@Entity
@DiscriminatorValue("LAWYER")
class Lawyer extends User {

    @Column(unique = true, length = 20)
    private String barCouncilId;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Specialization specialization;

    private int experienceYears;

    @Column(length = 40)
    private String city;

    private boolean available;

    protected Lawyer() {
        // for JPA
    }

    Lawyer(String userId, String name, String email, String plainPassword, String phone, String city,
           String barCouncilId, Specialization specialization, int experienceYears) {
        super(userId, name, email, plainPassword, phone, Role.LAWYER);
        this.city = city;
        this.barCouncilId = barCouncilId;
        this.specialization = specialization;
        this.experienceYears = experienceYears;
        this.available = true;
    }

    public String getBarCouncilId() {
        return barCouncilId;
    }

    public Specialization getSpecialization() {
        return specialization;
    }

    public int getExperienceYears() {
        return experienceYears;
    }

    @Override
    public String getCity() {
        return city;
    }

    @Override
    public void setCity(String city) {
        this.city = city;
    }

    public boolean isAvailable() {
        return available;
    }

    public void setAvailable(boolean available) {
        this.available = available;
    }

    @Override
    public String getDashboardTitle() {
        return "Lawyer Dashboard: Adv. " + getName();
    }

    @Override
    public Map<String, String> getProfileDetails() {
        Map<String, String> details = super.getProfileDetails();
        details.put("Bar Council ID", barCouncilId);
        details.put("Specialization", specialization.getDisplayName());
        details.put("Experience", experienceYears + " years");
        details.put("Availability", available ? "Available for new clients" : "Not available");
        return details;
    }
}

// ---------------------------------------------------------------- issues and requests (associations)

/** A problem written by a client, with the articles and steps the matcher found for it. */
@Entity
@Table(name = "legal_issues")
class LegalIssue {

    @Id
    private String issueId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "client_id")
    private Client client;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(nullable = false, length = 3000)
    private String description;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "issue_articles", joinColumns = @JoinColumn(name = "issue_id"))
    @OrderColumn(name = "position")
    @Column(name = "article_number", length = 20)
    private List<String> matchedArticleNumbers = new ArrayList<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "issue_steps", joinColumns = @JoinColumn(name = "issue_id"))
    @OrderColumn(name = "position")
    @Column(name = "step", length = 1000)
    private List<String> suggestedNextSteps = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private IssueStatus status;

    private LocalDateTime createdAt;

    protected LegalIssue() {
        // for JPA
    }

    LegalIssue(String issueId, Client client, String title, String description) {
        this.issueId = issueId;
        this.client = client;
        this.title = title;
        this.description = description;
        this.status = IssueStatus.OPEN;
        this.createdAt = LocalDateTime.now();
    }

    public String getIssueId() {
        return issueId;
    }

    public Client getClient() {
        return client;
    }

    public String getClientId() {
        return client.getUserId();
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public List<String> getMatchedArticleNumbers() {
        return Collections.unmodifiableList(matchedArticleNumbers);
    }

    public void setMatchedArticleNumbers(List<String> articleNumbers) {
        matchedArticleNumbers = new ArrayList<>(articleNumbers);
    }

    public List<String> getSuggestedNextSteps() {
        return Collections.unmodifiableList(suggestedNextSteps);
    }

    public void setSuggestedNextSteps(List<String> steps) {
        suggestedNextSteps = new ArrayList<>(steps);
    }

    public IssueStatus getStatus() {
        return status;
    }

    public void setStatus(IssueStatus status) {
        this.status = status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return issueId + " - " + title;
    }
}

/** Links a client to a lawyer, optionally about one of the client's issues. */
@Entity
@Table(name = "consultation_requests")
class ConsultationRequest {

    @Id
    private String requestId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "client_id")
    private Client client;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "lawyer_id")
    private Lawyer lawyer;

    /** Optional: a request can be a general enquiry. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "issue_id")
    private LegalIssue issue;

    @Column(nullable = false, length = 2000)
    private String message;

    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private RequestStatus status;

    @Column(length = 2000)
    private String lawyerResponse;

    private LocalDateTime createdAt;
    private LocalDateTime respondedAt;

    protected ConsultationRequest() {
        // for JPA
    }

    ConsultationRequest(String requestId, Client client, Lawyer lawyer, LegalIssue issue, String message) {
        this.requestId = requestId;
        this.client = client;
        this.lawyer = lawyer;
        this.issue = issue;
        this.message = message;
        this.status = RequestStatus.PENDING;
        this.createdAt = LocalDateTime.now();
    }

    public String getRequestId() {
        return requestId;
    }

    public Client getClient() {
        return client;
    }

    public Lawyer getLawyer() {
        return lawyer;
    }

    public LegalIssue getIssue() {
        return issue;
    }

    public String getClientId() {
        return client.getUserId();
    }

    public String getLawyerId() {
        return lawyer.getUserId();
    }

    public String getIssueId() {
        return issue == null ? null : issue.getIssueId();
    }

    public String getMessage() {
        return message;
    }

    public RequestStatus getStatus() {
        return status;
    }

    /** Sets the status from its name, e.g. "ACCEPTED". */
    public void setStatus(String statusName) {
        try {
            this.status = RequestStatus.valueOf(statusName.trim().toUpperCase());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Unknown request status: " + statusName, e);
        }
    }

    public String getLawyerResponse() {
        return lawyerResponse;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getRespondedAt() {
        return respondedAt;
    }

    /** The lawyer accepts or declines, with an optional message to the client. */
    public void respond(RequestStatus decision, String response) {
        if (decision == RequestStatus.PENDING) {
            throw new IllegalArgumentException("A response must accept or decline the request.");
        }
        this.status = decision;
        this.lawyerResponse = response;
        this.respondedAt = LocalDateTime.now();
    }
}

// ---------------------------------------------------------------- constitution

/** One article of the Constitution with its plain-language guidance (from the CSV file). */
class ConstitutionArticle {
    static final int WORD_MATCH_POINTS = 2;
    static final int PHRASE_MATCH_POINTS = 4;
    static final int PARTIAL_PHRASE_POINTS = 2;

    private final String articleNumber;
    private final String title;
    private final String part;
    private final Specialization category;
    private final String summary;
    private final List<String> keywords;
    private final List<String> nextSteps;
    private final String officialText;
    /** Keywords split into normalised words once, so matching is fast. */
    private final List<List<String>> keywordTokens = new ArrayList<>();

    ConstitutionArticle(String articleNumber, String title, String part, Specialization category, String summary,
                        List<String> keywords, List<String> nextSteps, String officialText) {
        this.articleNumber = articleNumber;
        this.title = title;
        this.part = part;
        this.category = category;
        this.summary = summary;
        this.keywords = new ArrayList<>(keywords);
        this.nextSteps = new ArrayList<>(nextSteps);
        this.officialText = officialText;
        for (String keyword : this.keywords) {
            List<String> tokens = TextUtils.tokenize(keyword);
            // two keywords can mean the same after synonyms are applied: count them once
            if (!tokens.isEmpty() && !keywordTokens.contains(tokens)) {
                keywordTokens.add(tokens);
            }
        }
    }

    public String getArticleNumber() {
        return articleNumber;
    }

    public String getTitle() {
        return title;
    }

    public String getPart() {
        return part;
    }

    public Specialization getCategory() {
        return category;
    }

    public String getSummary() {
        return summary;
    }

    public List<String> getKeywords() {
        return Collections.unmodifiableList(keywords);
    }

    public List<String> getNextSteps() {
        return Collections.unmodifiableList(nextSteps);
    }

    public String getOfficialText() {
        return officialText;
    }

    /** The official text split into its clauses, for display. */
    public List<String> getOfficialParagraphs() {
        List<String> list = new ArrayList<>();
        for (String line : officialText.split("\n")) {
            if (!line.trim().isEmpty()) {
                list.add(line.trim());
            }
        }
        return list;
    }

    /**
     * Scores how well this article fits an issue. The tokens come from TextUtils.tokenize,
     * so both sides are normalised the same way. One word: 2 points; a whole phrase: 4;
     * all words of a phrase but not together: 2.
     */
    public int calculateMatchScore(List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) {
            return 0;
        }
        String joined = " " + String.join(" ", tokens) + " ";
        int score = 0;
        for (List<String> kw : keywordTokens) {
            if (kw.size() == 1) {
                if (tokens.contains(kw.get(0))) {
                    score += WORD_MATCH_POINTS;
                }
            } else if (joined.contains(" " + String.join(" ", kw) + " ")) {
                score += PHRASE_MATCH_POINTS;
            } else if (tokens.containsAll(kw)) {
                score += PARTIAL_PHRASE_POINTS;
            }
        }
        return score;
    }

    @Override
    public String toString() {
        return articleNumber + " - " + title;
    }
}

// ---------------------------------------------------------------- a lawyer's case record

/** A completed case a lawyer has handled, added from the Lawyer Portal and shown to clients. Lawyer 1 to 0..* CaseRecord. */
@Entity
@Table(name = "lawyer_cases")
class CaseRecord {

    @Id
    private String caseId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "lawyer_id")
    private Lawyer lawyer;

    @Column(nullable = false, length = 100)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Specialization caseType;

    @Column(length = 40)
    private String caseNumber;

    @Column(nullable = false, length = 100)
    private String courtName;

    @Column(nullable = false, length = 40)
    private String city;

    private int yearDecided;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private CaseSide side;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private CaseResult result;

    @Column(nullable = false, length = 2000)
    private String description;

    private LocalDateTime addedAt;

    protected CaseRecord() {
        // for JPA
    }

    CaseRecord(String caseId, Lawyer lawyer) {
        this.caseId = caseId;
        this.lawyer = lawyer;
        this.addedAt = LocalDateTime.now();
    }

    /** Sets every detail at once (used when the case is added and when it is edited). */
    void setDetails(String title, Specialization caseType, String caseNumber, String courtName, String city,
                    int yearDecided, CaseSide side, CaseResult result, String description) {
        this.title = title;
        this.caseType = caseType;
        this.caseNumber = caseNumber;
        this.courtName = courtName;
        this.city = city;
        this.yearDecided = yearDecided;
        this.side = side;
        this.result = result;
        this.description = description;
    }

    public String getCaseId() {
        return caseId;
    }

    public Lawyer getLawyer() {
        return lawyer;
    }

    public String getTitle() {
        return title;
    }

    public Specialization getCaseType() {
        return caseType;
    }

    public String getCaseNumber() {
        return caseNumber;
    }

    public String getCourtName() {
        return courtName;
    }

    public String getCity() {
        return city;
    }

    public int getYearDecided() {
        return yearDecided;
    }

    public CaseSide getSide() {
        return side;
    }

    public CaseResult getResult() {
        return result;
    }

    public String getDescription() {
        return description;
    }

    public LocalDateTime getAddedAt() {
        return addedAt;
    }
}

/** Totals of a lawyer's case record, for the lists ("12 cases, 9 won"). */
class CaseStats {
    private int total;
    private int won;
    private int lost;
    private int settled;
    private int other;

    void add(CaseResult result) {
        total++;
        if (result == CaseResult.WON) {
            won++;
        } else if (result == CaseResult.LOST) {
            lost++;
        } else if (result == CaseResult.SETTLED) {
            settled++;
        } else {
            other++;
        }
    }

    public int getTotal() {
        return total;
    }

    public int getWon() {
        return won;
    }

    public int getLost() {
        return lost;
    }

    public int getSettled() {
        return settled;
    }

    public int getOther() {
        return other;
    }

    /** Share of cases won, in whole percent (0 when there are no cases). */
    public int getWinPercent() {
        return total == 0 ? 0 : Math.round(won * 100f / total);
    }

    /** "12 cases, 9 won" or "No cases added yet". */
    public String getSummary() {
        if (total == 0) {
            return "No cases added yet";
        }
        return total + (total == 1 ? " case, " : " cases, ") + won + " won";
    }
}

/** An article together with how well it matched. */
class MatchResult {
    private final ConstitutionArticle article;
    private final int score;

    MatchResult(ConstitutionArticle article, int score) {
        this.article = article;
        this.score = score;
    }

    public ConstitutionArticle getArticle() {
        return article;
    }

    public int getScore() {
        return score;
    }

    /** Words instead of numbers for the result page. */
    public String getStrengthLabel() {
        if (score >= 8) {
            return "Strong match";
        }
        return score >= 4 ? "Good match" : "Possible match";
    }
}
