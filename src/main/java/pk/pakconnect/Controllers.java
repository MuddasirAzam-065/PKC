package pk.pakconnect;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/*
 * CONTROLLERS MODULE (Spring MVC)
 * Each controller answers the requests of one area and fills the model for its Thymeleaf page:
 *   HomeController    -> index.html, constitution.html
 *   AuthController    -> login.html, register.html
 *   ClientController  -> client-dashboard.html
 *   LawyerController  -> lawyer-dashboard.html
 *   AdminController   -> admin-dashboard.html
 *   AuthController also -> forgot-password.html
 *   GlobalExceptionHandler (@ControllerAdvice) -> error.html
 */

// ---------------------------------------------------------------- shared

/** What every controller needs: the services and "who is logged in". */
abstract class BaseController {
    static final String SESSION_USER = "userId";
    static final int MAX_LAWYERS_SHOWN = 6;

    protected final DataManager dataManager;
    protected final ConstitutionMatcher matcher;

    protected BaseController(DataManager dataManager, ConstitutionMatcher matcher) {
        this.dataManager = dataManager;
        this.matcher = matcher;
    }

    /** Available in every page as ${currentUser} (null when nobody is logged in). */
    @ModelAttribute("currentUser")
    public User currentUser(HttpSession session) {
        return dataManager.findUser((String) session.getAttribute(SESSION_USER));
    }

    /** Where a user's dashboard is. */
    static String dashboardOf(User user) {
        if (user instanceof Admin) {
            return "/admin";
        }
        return user instanceof Lawyer ? "/lawyer" : "/client";
    }

    /** Runs the matcher on a problem; the same steps for the quick check and for a client's new issue. */
    protected CheckResult check(String text) {
        CheckResult r = new CheckResult();
        r.text = text;
        r.general = matcher.isGeneralQuestion(text);
        r.results = matcher.matchWithScores(text);
        List<ConstitutionArticle> matched = new ArrayList<>();
        for (MatchResult m : r.results) {
            matched.add(m.getArticle());
        }
        r.matched = matched;
        r.steps = matcher.getNextSteps(matched, text);
        r.specializations = r.isSpecific() ? matcher.getRelevantSpecializations(matched)
                : Collections.singleton(Specialization.CONSTITUTIONAL);
        r.rights = matcher.getFundamentalRights();
        // available lawyers of the suggested areas of law, the most relevant area first
        List<Lawyer> lawyers = new ArrayList<>();
        if (r.isSpecific()) {
            for (Specialization s : r.specializations) {
                for (Lawyer l : dataManager.searchLawyers(s, "", true)) {
                    if (lawyers.size() < MAX_LAWYERS_SHOWN) {
                        lawyers.add(l);
                    }
                }
            }
        }
        r.lawyers = lawyers;
        r.caseStats = lawyers.isEmpty() ? new HashMap<>() : dataManager.getCaseStatsByLawyer();
        return r;
    }
}

/** The result of checking one problem, shown by the result fragment of the pages. */
class CheckResult {
    String text;
    boolean general;
    List<MatchResult> results;
    List<ConstitutionArticle> matched;
    List<String> steps;
    Set<Specialization> specializations;
    List<ConstitutionArticle> rights;
    List<Lawyer> lawyers = new ArrayList<>();
    Map<String, CaseStats> caseStats = new HashMap<>();
    LegalIssue savedIssue;

    /** False for a general question ("What are my rights?") or when nothing matched. */
    public boolean isSpecific() {
        return !general && !results.isEmpty();
    }

    public boolean isGeneral() {
        return general;
    }

    public List<MatchResult> getResults() {
        return results;
    }

    public List<String> getSteps() {
        return steps;
    }

    public Set<Specialization> getSpecializations() {
        return specializations;
    }

    public Specialization getMainSpecialization() {
        return specializations.iterator().next();
    }

    public List<ConstitutionArticle> getRights() {
        return rights;
    }

    /** Available lawyers of the suggested areas of law. */
    public List<Lawyer> getLawyers() {
        return lawyers;
    }

    /** Case totals of the shown lawyers, by lawyer ID. */
    public Map<String, CaseStats> getCaseStats() {
        return caseStats;
    }

    public LegalIssue getSavedIssue() {
        return savedIssue;
    }
}

// ---------------------------------------------------------------- HomeController

/** Front page and the Quick Constitution Lookup (no login needed). */
@Controller
class HomeController extends BaseController {

    HomeController(DataManager dataManager, ConstitutionMatcher matcher) {
        super(dataManager, matcher);
    }

    @GetMapping("/")
    public String index() {
        return "index";
    }

    @GetMapping("/constitution")
    public String constitution(@RequestParam(defaultValue = "") String q,
                               @RequestParam(name = "article", defaultValue = "") String articleNumber, Model model) {
        List<ConstitutionArticle> found = matcher.search(q);
        ConstitutionArticle selected = matcher.findByNumber(articleNumber);
        if (selected == null && !q.trim().isEmpty() && !found.isEmpty()) {
            selected = found.get(0);
        }
        model.addAttribute("q", q);
        model.addAttribute("articles", found);
        model.addAttribute("total", matcher.getArticles().size());
        model.addAttribute("selected", selected);
        return "constitution";
    }

    /** Check a problem without saving it. */
    @PostMapping("/constitution/check")
    public String quickCheck(@RequestParam(defaultValue = "") String text, Model model) {
        model.addAttribute("q", "");
        model.addAttribute("articles", matcher.getArticles());
        model.addAttribute("total", matcher.getArticles().size());
        model.addAttribute("checkText", text);
        if (text.trim().length() < 10) {
            model.addAttribute("error", "Please write a little more about the problem.");
        } else {
            model.addAttribute("result", check(text));
        }
        return "constitution";
    }
}

// ---------------------------------------------------------------- AuthController

/** Login, registration and forgot password for the Client and Lawyer Portals, admin login, and logout. */
@Controller
class AuthController extends BaseController {

    AuthController(DataManager dataManager, ConstitutionMatcher matcher) {
        super(dataManager, matcher);
    }

    /** Session attributes of the forgot-password steps. */
    static final String RESET_USER = "resetUserId";
    static final String RESET_FAILS = "resetFailures";
    static final int MAX_RESET_FAILURES = 5;

    private static Role role(String name) {
        if ("admin".equalsIgnoreCase(name)) {
            return Role.ADMIN;
        }
        return "lawyer".equalsIgnoreCase(name) ? Role.LAWYER : Role.CLIENT;
    }

    @GetMapping("/login")
    public String loginForm(@RequestParam(defaultValue = "client") String role, Model model) {
        model.addAttribute("role", role(role));
        if (!model.containsAttribute("email")) {
            model.addAttribute("email", ""); // after registering, the new email is already filled in
        }
        return "login";
    }

    @PostMapping("/login")
    public String login(@RequestParam(defaultValue = "client") String role, @RequestParam(defaultValue = "") String email,
                        @RequestParam(defaultValue = "") String password, HttpServletRequest request, Model model) {
        Role portal = role(role);
        try {
            User user = dataManager.authenticateUser(email, password, portal);
            // a new session id at login, so an old one cannot be reused
            HttpSession old = request.getSession(false);
            if (old != null) {
                old.invalidate();
            }
            request.getSession(true).setAttribute(SESSION_USER, user.getUserId());
            return "redirect:" + dashboardOf(user);
        } catch (InvalidInputException | AuthenticationException e) {
            model.addAttribute("role", portal);
            model.addAttribute("email", email);
            model.addAttribute("error", e.getMessage());
            return "login";
        }
    }

    @GetMapping("/register")
    public String registerForm(@RequestParam(defaultValue = "client") String role, Model model) {
        model.addAttribute("role", role(role));
        model.addAttribute("form", new RegisterForm());
        model.addAttribute("specializations", Specialization.values());
        model.addAttribute("cities", ClientController.CITIES);
        return "register";
    }

    @PostMapping("/register")
    public String register(@RequestParam(defaultValue = "client") String role, @ModelAttribute("form") RegisterForm form,
                           Model model, RedirectAttributes redirect) {
        Role portal = role(role);
        try {
            User created = portal == Role.CLIENT
                    ? dataManager.registerClient(form.getName(), form.getEmail(), form.getPhone(), form.getCity(),
                    form.getPassword(), form.getConfirm())
                    : dataManager.registerLawyer(form.getName(), form.getEmail(), form.getPhone(), form.getCity(),
                    form.getPassword(), form.getConfirm(), form.getBarCouncilId(), form.getSpecialization(),
                    form.getExperience());
            redirect.addFlashAttribute("message", "Account created. Your ID is " + created.getUserId()
                    + ". You can log in now.");
            redirect.addFlashAttribute("email", created.getEmail());
            return "redirect:/login?role=" + role.toLowerCase();
        } catch (InvalidInputException | DuplicateUserException e) {
            model.addAttribute("role", portal);
            model.addAttribute("error", e.getMessage());
            model.addAttribute("specializations", Specialization.values());
            model.addAttribute("cities", ClientController.CITIES);
            form.setPassword("");
            form.setConfirm("");
            return "register";
        }
    }

    // ---- forgot password: 1) name and mobile number, 2) new password

    @GetMapping("/forgot-password")
    public String forgotForm(@RequestParam(defaultValue = "client") String role, HttpSession session, Model model) {
        Role portal = role(role) == Role.ADMIN ? Role.CLIENT : role(role);
        session.removeAttribute(RESET_USER);
        model.addAttribute("role", portal);
        model.addAttribute("step", 1);
        model.addAttribute("name", "");
        model.addAttribute("phone", "");
        return "forgot-password";
    }

    @PostMapping("/forgot-password/verify")
    public String forgotVerify(@RequestParam(defaultValue = "client") String role, @RequestParam(defaultValue = "") String name,
                               @RequestParam(defaultValue = "") String phone, HttpSession session, Model model) {
        Role portal = role(role) == Role.ADMIN ? Role.CLIENT : role(role);
        model.addAttribute("role", portal);
        model.addAttribute("name", name);
        model.addAttribute("phone", phone);
        Integer fails = (Integer) session.getAttribute(RESET_FAILS);
        if (fails != null && fails >= MAX_RESET_FAILURES) {
            model.addAttribute("step", 1);
            model.addAttribute("error", "Too many wrong attempts. Please close the browser and try again later.");
            return "forgot-password";
        }
        try {
            User user = dataManager.findAccountForReset(portal, name, phone);
            session.setAttribute(RESET_USER, user.getUserId());
            session.removeAttribute(RESET_FAILS);
            model.addAttribute("step", 2);
            model.addAttribute("resetEmail", user.getEmail());
        } catch (InvalidInputException | AuthenticationException e) {
            session.setAttribute(RESET_FAILS, fails == null ? 1 : fails + 1);
            model.addAttribute("step", 1);
            model.addAttribute("error", e.getMessage());
        }
        return "forgot-password";
    }

    @PostMapping("/forgot-password/reset")
    public String forgotReset(@RequestParam(defaultValue = "client") String role, @RequestParam(defaultValue = "") String password,
                              @RequestParam(defaultValue = "") String confirm, HttpSession session, Model model,
                              RedirectAttributes redirect) {
        Role portal = role(role) == Role.ADMIN ? Role.CLIENT : role(role);
        String userId = (String) session.getAttribute(RESET_USER);
        if (userId == null) {
            // step 1 was not done in this session
            return "redirect:/forgot-password?role=" + portal.name().toLowerCase();
        }
        try {
            User user = dataManager.resetPassword(userId, password, confirm);
            session.removeAttribute(RESET_USER);
            redirect.addFlashAttribute("message", "Your password has been changed. Log in with the new password.");
            redirect.addFlashAttribute("email", user.getEmail());
            return "redirect:/login?role=" + portal.name().toLowerCase();
        } catch (InvalidInputException e) {
            User user = dataManager.findUser(userId);
            model.addAttribute("role", portal);
            model.addAttribute("step", 2);
            model.addAttribute("resetEmail", user == null ? "" : user.getEmail());
            model.addAttribute("error", e.getMessage());
            return "forgot-password";
        }
    }

    @PostMapping("/logout")
    public String logout(HttpSession session, RedirectAttributes redirect) {
        session.invalidate();
        redirect.addFlashAttribute("message", "You have logged out.");
        return "redirect:/";
    }
}

/** The fields of the registration form (filled by Spring from the request). */
class RegisterForm {
    private String name = "";
    private String email = "";
    private String phone = "";
    private String city = "";
    private String password = "";
    private String confirm = "";
    private String barCouncilId = "";
    private String specialization = "";
    private String experience = "";

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getCity() { return city; }
    public void setCity(String city) { this.city = city; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getConfirm() { return confirm; }
    public void setConfirm(String confirm) { this.confirm = confirm; }
    public String getBarCouncilId() { return barCouncilId; }
    public void setBarCouncilId(String barCouncilId) { this.barCouncilId = barCouncilId; }
    public String getSpecialization() { return specialization; }
    public void setSpecialization(String specialization) { this.specialization = specialization; }
    public String getExperience() { return experience; }
    public void setExperience(String experience) { this.experience = experience; }
}

// ---------------------------------------------------------------- ClientController

/** Everything a logged-in client does: new issue, my issues, find a lawyer, my requests, profile. */
@Controller
@RequestMapping("/client")
class ClientController extends BaseController {
    static final List<String> CITIES = Arrays.asList(
            "Islamabad", "Karachi", "Lahore", "Peshawar", "Quetta", "Rawalpindi", "Faisalabad", "Multan",
            "Hyderabad", "Gujranwala", "Sialkot", "Bahawalpur", "Sukkur", "Abbottabad", "Gilgit", "Muzaffarabad");

    /** {title, description} examples so users (and examiners) can try the matcher quickly. */
    static final String[][] EXAMPLES = {
            {"Brother arrested, not produced before magistrate",
                    "The police arrested my brother two days ago without telling us the reason. He has not been produced "
                            + "before a magistrate and we are not allowed to meet him or call a lawyer."},
            {"Robbed at gunpoint",
                    "Two men came in from the back door, held a gun on me and took my car and my phone."},
            {"Illegal occupation of my plot",
                    "Some people have illegally occupied (qabza) my inherited plot and are threatening me."},
            {"Salary not paid and fired",
                    "My employer has not paid my salary for three months and fired me when I asked for it."},
            {"Admission refused because of religion",
                    "A government college refused my admission even though I meet the merit, because of my religion."},
            {"Maintenance after divorce",
                    "My husband gave me talaq and is not paying maintenance for our two children."},
    };

    ClientController(DataManager dataManager, ConstitutionMatcher matcher) {
        super(dataManager, matcher);
    }

    @GetMapping
    public String dashboard(@ModelAttribute(name = "currentUser", binding = false) User user,
                            @RequestParam(defaultValue = "new") String tab,
                            @RequestParam(defaultValue = "") String sel,
                            @RequestParam(defaultValue = "") String spec,
                            @RequestParam(defaultValue = "") String city,
                            @RequestParam(defaultValue = "") String issue,
                            @RequestParam(defaultValue = "") String lawyer,
                            @RequestParam(required = false) String available,
                            @RequestParam(required = false) String filtered,
                            @RequestParam(required = false) Integer example,
                            @RequestParam(defaultValue = "") String profile,
                            Model model) {
        if (!(user instanceof Client)) {
            return "redirect:/login?role=client";
        }
        Client client = (Client) user;
        switch (tab) {
            case "issues":
                fillIssues(client, sel, model);
                break;
            case "lawyers":
                fillLawyers(client, spec, city, filtered == null || "1".equals(available),
                        issue, lawyer, model);
                fillLawyerProfile(profile, model);
                break;
            case "requests":
                fillRequests(client, sel, model);
                break;
            case "profile":
                break;
            default:
                tab = "new";
                String[] ex = example != null && example >= 0 && example < EXAMPLES.length ? EXAMPLES[example] : null;
                model.addAttribute("title", ex == null ? "" : ex[0]);
                model.addAttribute("description", ex == null ? "" : ex[1]);
        }
        return page(client, tab, model);
    }

    private String page(Client client, String tab, Model model) {
        model.addAttribute("tab", tab);
        model.addAttribute("client", client);
        model.addAttribute("examples", EXAMPLES);
        model.addAttribute("issueCount", dataManager.getIssuesByClient(client).size());
        model.addAttribute("requestCount", dataManager.getRequestsForClient(client).size());
        model.addAttribute("cities", CITIES);
        return "client-dashboard";
    }

    /** Submit an issue: show the matched articles and next steps, and save it. */
    @PostMapping("/issues")
    public String submitIssue(@ModelAttribute(name = "currentUser", binding = false) User user, @RequestParam(defaultValue = "") String title,
                              @RequestParam(defaultValue = "") String description, Model model) {
        if (!(user instanceof Client)) {
            return "redirect:/login?role=client";
        }
        Client client = (Client) user;
        model.addAttribute("title", title);
        model.addAttribute("description", description);
        String text = title + " " + description;
        CheckResult result = check(text);
        if (!text.trim().isEmpty() && !result.isSpecific()) {
            // a general question or nothing matched: explain, but save nothing
            model.addAttribute("result", result);
            return page(client, "new", model);
        }
        try {
            result.savedIssue = dataManager.saveIssue(client, title, description, result.matched, result.steps);
            model.addAttribute("result", result);
        } catch (InvalidInputException e) {
            model.addAttribute("error", e.getMessage());
        }
        return page(client, "new", model);
    }

    private void fillIssues(Client client, String selectedId, Model model) {
        model.addAttribute("issues", dataManager.getIssuesByClient(client));
        LegalIssue selected = dataManager.findIssueForClient(client, selectedId);
        model.addAttribute("selectedIssue", selected);
        if (selected != null) {
            List<ConstitutionArticle> articles = new ArrayList<>();
            for (String n : selected.getMatchedArticleNumbers()) {
                ConstitutionArticle a = matcher.findByNumber(n);
                if (a != null) {
                    articles.add(a);
                }
            }
            model.addAttribute("issueArticles", articles);
            model.addAttribute("issueSpecialization", matcher.getRelevantSpecializations(articles).iterator().next());
        }
    }

    @PostMapping("/issues/{issueId}/close")
    public String closeIssue(@ModelAttribute(name = "currentUser", binding = false) User user, @PathVariable String issueId,
                             RedirectAttributes redirect) {
        if (!(user instanceof Client)) {
            return "redirect:/login?role=client";
        }
        try {
            dataManager.closeIssue((Client) user, issueId);
            redirect.addFlashAttribute("message", "Issue " + issueId + " is now closed.");
        } catch (InvalidInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        redirect.addAttribute("tab", "issues");
        redirect.addAttribute("sel", issueId);
        return "redirect:/client";
    }

    private void fillLawyers(Client client, String spec, String city, boolean availableOnly, String issueId,
                             String lawyerId, Model model) {
        Specialization specialization = null;
        try {
            specialization = spec.isEmpty() ? null : Specialization.valueOf(spec);
        } catch (IllegalArgumentException e) {
            spec = "";
        }
        model.addAttribute("spec", spec);
        model.addAttribute("city", city);
        model.addAttribute("availableOnly", availableOnly);
        model.addAttribute("specializations", Specialization.values());
        model.addAttribute("lawyerCities", dataManager.getLawyerCities());
        model.addAttribute("lawyers", dataManager.searchLawyers(specialization, city, availableOnly));
        LegalIssue linked = dataManager.findIssueForClient(client, issueId);
        model.addAttribute("linkedIssue", linked);

        User chosen = dataManager.findUser(lawyerId);
        if (chosen instanceof Lawyer) {
            Lawyer lawyer = (Lawyer) chosen;
            model.addAttribute("chosenLawyer", lawyer);
            List<LegalIssue> open = new ArrayList<>();
            for (LegalIssue i : dataManager.getIssuesByClient(client)) {
                if (i.getStatus() != IssueStatus.CLOSED) {
                    open.add(i);
                }
            }
            model.addAttribute("openIssues", open);
            model.addAttribute("requestMessage", "Dear Adv. " + lawyer.getName() + ",\n\nI would like to request a "
                    + "consultation about my legal matter. Please let me know if you are able to assist.\n\nRegards,\n"
                    + client.getName());
        }
    }

    /** A lawyer's profile with the full case record, opened from the lawyer list. */
    private void fillLawyerProfile(String lawyerId, Model model) {
        model.addAttribute("caseStats", dataManager.getCaseStatsByLawyer());
        User u = dataManager.findUser(lawyerId);
        if (u instanceof Lawyer) {
            Lawyer l = (Lawyer) u;
            model.addAttribute("profileLawyer", l);
            model.addAttribute("profileCases", dataManager.getCasesForLawyer(l));
            model.addAttribute("profileStats", dataManager.getCaseStats(l));
        }
    }

    /** Send a consultation request to the chosen lawyer. */
    @PostMapping("/requests")
    public String sendRequest(@ModelAttribute(name = "currentUser", binding = false) User user, @RequestParam(defaultValue = "") String lawyerId,
                              @RequestParam(defaultValue = "") String issueId, @RequestParam(defaultValue = "") String message,
                              RedirectAttributes redirect) {
        if (!(user instanceof Client)) {
            return "redirect:/login?role=client";
        }
        try {
            ConsultationRequest r = dataManager.saveRequest((Client) user, lawyerId, issueId, message);
            redirect.addFlashAttribute("message", "Request " + r.getRequestId() + " sent to Adv. "
                    + r.getLawyer().getName() + ". The reply will appear here.");
            redirect.addAttribute("tab", "requests");
            redirect.addAttribute("sel", r.getRequestId());
        } catch (InvalidInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            redirect.addAttribute("tab", "lawyers");
            redirect.addAttribute("lawyer", lawyerId);
            redirect.addAttribute("issue", issueId);
        }
        return "redirect:/client";
    }

    private void fillRequests(Client client, String selectedId, Model model) {
        List<ConsultationRequest> list = dataManager.getRequestsForClient(client);
        model.addAttribute("requests", list);
        for (ConsultationRequest r : list) {
            if (r.getRequestId().equals(selectedId)) {
                model.addAttribute("selectedRequest", r);
            }
        }
    }

    @PostMapping("/profile")
    public String updateProfile(@ModelAttribute(name = "currentUser", binding = false) User user, @RequestParam(defaultValue = "") String phone,
                                @RequestParam(defaultValue = "") String city, RedirectAttributes redirect) {
        if (!(user instanceof Client)) {
            return "redirect:/login?role=client";
        }
        return ProfileActions.updateContact(dataManager, user, phone, city, redirect, "/client");
    }

    @PostMapping("/password")
    public String changePassword(@ModelAttribute(name = "currentUser", binding = false) User user, @RequestParam(defaultValue = "") String current,
                                 @RequestParam(defaultValue = "") String password,
                                 @RequestParam(defaultValue = "") String confirm, RedirectAttributes redirect) {
        if (!(user instanceof Client)) {
            return "redirect:/login?role=client";
        }
        return ProfileActions.changePassword(dataManager, user, current, password, confirm, redirect, "/client");
    }
}

/** Profile changes, shared by both dashboards. */
final class ProfileActions {
    private ProfileActions() {
    }

    static String updateContact(DataManager dm, User user, String phone, String city, RedirectAttributes redirect,
                                String dashboard) {
        try {
            dm.updateContactDetails(user, phone, city);
            redirect.addFlashAttribute("message", "Contact details updated.");
        } catch (InvalidInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        redirect.addAttribute("tab", "profile");
        return "redirect:" + dashboard;
    }

    static String changePassword(DataManager dm, User user, String current, String password, String confirm,
                                 RedirectAttributes redirect, String dashboard) {
        try {
            dm.changePassword(user, current, password, confirm);
            redirect.addFlashAttribute("message", "Password changed successfully.");
        } catch (InvalidInputException | AuthenticationException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        redirect.addAttribute("tab", "profile");
        return "redirect:" + dashboard;
    }
}

// ---------------------------------------------------------------- LawyerController

/** A logged-in lawyer: incoming requests (accept / decline), availability and profile. */
@Controller
@RequestMapping("/lawyer")
class LawyerController extends BaseController {

    LawyerController(DataManager dataManager, ConstitutionMatcher matcher) {
        super(dataManager, matcher);
    }

    @GetMapping
    public String dashboard(@ModelAttribute(name = "currentUser", binding = false) User user, @RequestParam(defaultValue = "requests") String tab,
                            @RequestParam(defaultValue = "PENDING") String show, @RequestParam(defaultValue = "") String sel,
                            @RequestParam(defaultValue = "") String edit, Model model) {
        if (!(user instanceof Lawyer)) {
            return "redirect:/login?role=lawyer";
        }
        Lawyer lawyer = (Lawyer) user;
        RequestStatus status = null;
        try {
            status = "ALL".equals(show) ? null : RequestStatus.valueOf(show);
        } catch (IllegalArgumentException e) {
            show = "ALL";
        }
        List<ConsultationRequest> list = dataManager.getRequestsForLawyer(lawyer, status);
        model.addAttribute("tab", "profile".equals(tab) || "cases".equals(tab) ? tab : "requests");
        model.addAttribute("lawyer", lawyer);
        model.addAttribute("cases", dataManager.getCasesForLawyer(lawyer));
        model.addAttribute("caseStats", dataManager.getCaseStats(lawyer));
        if ("cases".equals(tab)) {
            fillCaseForm(lawyer, edit, model);
        }
        model.addAttribute("show", show);
        model.addAttribute("statuses", RequestStatus.values());
        model.addAttribute("requests", list);
        model.addAttribute("pending", dataManager.countRequests(lawyer, RequestStatus.PENDING));
        model.addAttribute("accepted", dataManager.countRequests(lawyer, RequestStatus.ACCEPTED));
        model.addAttribute("declined", dataManager.countRequests(lawyer, RequestStatus.DECLINED));
        model.addAttribute("cities", ClientController.CITIES);
        for (ConsultationRequest r : list) {
            if (r.getRequestId().equals(sel)) {
                model.addAttribute("selectedRequest", r);
            }
        }
        return "lawyer-dashboard";
    }

    /** Values of the add / edit case form: kept from a failed save, or from the case being edited, or defaults. */
    private void fillCaseForm(Lawyer lawyer, String editId, Model model) {
        model.addAttribute("specializations", Specialization.values());
        model.addAttribute("sides", CaseSide.values());
        model.addAttribute("results", CaseResult.values());
        if (model.containsAttribute("caseForm")) {
            return; // the values the lawyer typed before an error
        }
        Map<String, String> f = new LinkedHashMap<>();
        CaseRecord c = null;
        if (!editId.isEmpty()) {
            try {
                c = dataManager.findCaseOfLawyer(lawyer, editId);
            } catch (InvalidInputException e) {
                model.addAttribute("error", e.getMessage());
            }
        }
        f.put("caseId", c == null ? "" : c.getCaseId());
        f.put("title", c == null ? "" : c.getTitle());
        f.put("caseType", c == null ? lawyer.getSpecialization().name() : c.getCaseType().name());
        f.put("caseNumber", c == null ? "" : c.getCaseNumber());
        f.put("courtName", c == null ? "" : c.getCourtName());
        f.put("city", c == null ? lawyer.getCity() : c.getCity());
        f.put("year", c == null ? String.valueOf(java.time.Year.now().getValue()) : String.valueOf(c.getYearDecided()));
        f.put("side", c == null ? "" : c.getSide().name());
        f.put("result", c == null ? "" : c.getResult().name());
        f.put("description", c == null ? "" : c.getDescription());
        model.addAttribute("caseForm", f);
    }

    /** Add a completed case, or save changes to one (caseId given). */
    @PostMapping("/cases")
    public String saveCase(@ModelAttribute(name = "currentUser", binding = false) User user,
                           @RequestParam Map<String, String> form, RedirectAttributes redirect) {
        if (!(user instanceof Lawyer)) {
            return "redirect:/login?role=lawyer";
        }
        String caseId = form.getOrDefault("caseId", "");
        try {
            CaseRecord c = dataManager.saveCase((Lawyer) user, caseId, form.get("title"), form.get("caseType"),
                    form.get("caseNumber"), form.get("courtName"), form.get("city"), form.get("year"), form.get("side"),
                    form.get("result"), form.get("description"));
            redirect.addFlashAttribute("message", (caseId.isEmpty() ? "Case " + c.getCaseId() + " added to"
                    : "Changes to " + c.getCaseId() + " saved in") + " your case record. Clients can now see it.");
        } catch (InvalidInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            redirect.addFlashAttribute("caseForm", form);
        }
        redirect.addAttribute("tab", "cases");
        return "redirect:/lawyer";
    }

    @PostMapping("/cases/{caseId}/delete")
    public String deleteCase(@ModelAttribute(name = "currentUser", binding = false) User user, @PathVariable String caseId,
                             RedirectAttributes redirect) {
        if (!(user instanceof Lawyer)) {
            return "redirect:/login?role=lawyer";
        }
        try {
            dataManager.deleteCase((Lawyer) user, caseId);
            redirect.addFlashAttribute("message", "Case " + caseId + " deleted from your case record.");
        } catch (InvalidInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        redirect.addAttribute("tab", "cases");
        return "redirect:/lawyer";
    }

    @PostMapping("/requests/{requestId}")
    public String respond(@ModelAttribute(name = "currentUser", binding = false) User user, @PathVariable String requestId,
                          @RequestParam(defaultValue = "") String decision, @RequestParam(defaultValue = "") String response,
                          @RequestParam(defaultValue = "PENDING") String show, RedirectAttributes redirect) {
        if (!(user instanceof Lawyer)) {
            return "redirect:/login?role=lawyer";
        }
        try {
            ConsultationRequest r = dataManager.updateRequestStatus((Lawyer) user, requestId, decision, response);
            redirect.addFlashAttribute("message", "Request " + requestId + " "
                    + (r.getStatus() == RequestStatus.ACCEPTED
                    ? "accepted. The client's contact details are now shown." : "declined."));
            show = r.getStatus().name();
        } catch (InvalidInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        redirect.addAttribute("show", show);
        redirect.addAttribute("sel", requestId);
        return "redirect:/lawyer";
    }

    @PostMapping("/availability")
    public String toggleAvailability(@ModelAttribute(name = "currentUser", binding = false) User user, RedirectAttributes redirect) {
        if (!(user instanceof Lawyer)) {
            return "redirect:/login?role=lawyer";
        }
        Lawyer lawyer = (Lawyer) user;
        dataManager.setLawyerAvailability(lawyer, !lawyer.isAvailable());
        redirect.addFlashAttribute("message", lawyer.isAvailable()
                ? "You are now shown to clients as available." : "You are now shown as not available.");
        return "redirect:/lawyer";
    }

    @PostMapping("/profile")
    public String updateProfile(@ModelAttribute(name = "currentUser", binding = false) User user, @RequestParam(defaultValue = "") String phone,
                                @RequestParam(defaultValue = "") String city, RedirectAttributes redirect) {
        if (!(user instanceof Lawyer)) {
            return "redirect:/login?role=lawyer";
        }
        return ProfileActions.updateContact(dataManager, user, phone, city, redirect, "/lawyer");
    }

    @PostMapping("/password")
    public String changePassword(@ModelAttribute(name = "currentUser", binding = false) User user, @RequestParam(defaultValue = "") String current,
                                 @RequestParam(defaultValue = "") String password,
                                 @RequestParam(defaultValue = "") String confirm, RedirectAttributes redirect) {
        if (!(user instanceof Lawyer)) {
            return "redirect:/login?role=lawyer";
        }
        return ProfileActions.changePassword(dataManager, user, current, password, confirm, redirect, "/lawyer");
    }
}

// ---------------------------------------------------------------- AdminController

/** The admin panel: overview, all users (reset password, delete), all issues, all requests, own profile. */
@Controller
@RequestMapping("/admin")
class AdminController extends BaseController {

    AdminController(DataManager dataManager, ConstitutionMatcher matcher) {
        super(dataManager, matcher);
    }

    @GetMapping
    public String dashboard(@ModelAttribute(name = "currentUser", binding = false) User user,
                            @RequestParam(defaultValue = "overview") String tab, Model model) {
        if (!(user instanceof Admin)) {
            return "redirect:/login?role=admin";
        }
        List<Client> clients = dataManager.getAllClients();
        List<Lawyer> lawyers = dataManager.getAllLawyers();
        model.addAttribute("clientCount", clients.size());
        model.addAttribute("lawyerCount", lawyers.size());
        model.addAttribute("availableCount", lawyers.stream().filter(Lawyer::isAvailable).count());
        model.addAttribute("issueCount", dataManager.countAllIssues());
        model.addAttribute("requestCount", dataManager.countAllRequests(null));
        model.addAttribute("pendingCount", dataManager.countAllRequests(RequestStatus.PENDING));
        model.addAttribute("acceptedCount", dataManager.countAllRequests(RequestStatus.ACCEPTED));
        model.addAttribute("declinedCount", dataManager.countAllRequests(RequestStatus.DECLINED));
        model.addAttribute("articleCount", matcher.getArticles().size());
        switch (tab) {
            case "clients":
                model.addAttribute("clients", clients);
                break;
            case "lawyers":
                model.addAttribute("lawyers", lawyers);
                model.addAttribute("caseStats", dataManager.getCaseStatsByLawyer());
                break;
            case "issues":
                model.addAttribute("issues", dataManager.getAllIssues());
                break;
            case "requests":
                model.addAttribute("requests", dataManager.getAllRequests());
                break;
            case "profile":
                model.addAttribute("cities", ClientController.CITIES);
                break;
            default:
                tab = "overview";
                List<ConsultationRequest> all = dataManager.getAllRequests();
                model.addAttribute("recentRequests", all.subList(0, Math.min(5, all.size())));
        }
        model.addAttribute("tab", tab);
        return "admin-dashboard";
    }

    /** Sets a new password for a client or lawyer (for example when they cannot use "forgot password"). */
    @PostMapping("/users/{userId}/password")
    public String resetUserPassword(@ModelAttribute(name = "currentUser", binding = false) User user,
                                    @PathVariable String userId, @RequestParam(defaultValue = "") String password,
                                    @RequestParam(defaultValue = "client") String back, RedirectAttributes redirect) {
        if (!(user instanceof Admin)) {
            return "redirect:/login?role=admin";
        }
        try {
            User target = dataManager.findUser(userId);
            if (target == null || target instanceof Admin) {
                throw new InvalidInputException("User", "Choose a client or lawyer account.");
            }
            dataManager.resetPassword(userId, password, password);
            redirect.addFlashAttribute("message", "New password set for " + target.getName() + " (" + userId + ").");
        } catch (InvalidInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        redirect.addAttribute("tab", "lawyers".equals(back) ? "lawyers" : "clients");
        return "redirect:/admin";
    }

    @PostMapping("/users/{userId}/delete")
    public String deleteUser(@ModelAttribute(name = "currentUser", binding = false) User user, @PathVariable String userId,
                             @RequestParam(defaultValue = "client") String back, RedirectAttributes redirect) {
        if (!(user instanceof Admin)) {
            return "redirect:/login?role=admin";
        }
        try {
            User deleted = dataManager.deleteUser(userId);
            redirect.addFlashAttribute("message", "Deleted " + deleted.getName() + " (" + userId
                    + ") with their issues and requests.");
        } catch (InvalidInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        redirect.addAttribute("tab", "lawyers".equals(back) ? "lawyers" : "clients");
        return "redirect:/admin";
    }

    @PostMapping("/profile")
    public String updateProfile(@ModelAttribute(name = "currentUser", binding = false) User user, @RequestParam(defaultValue = "") String phone,
                                @RequestParam(defaultValue = "") String city, RedirectAttributes redirect) {
        if (!(user instanceof Admin)) {
            return "redirect:/login?role=admin";
        }
        return ProfileActions.updateContact(dataManager, user, phone, city, redirect, "/admin");
    }

    @PostMapping("/password")
    public String changePassword(@ModelAttribute(name = "currentUser", binding = false) User user, @RequestParam(defaultValue = "") String current,
                                 @RequestParam(defaultValue = "") String password,
                                 @RequestParam(defaultValue = "") String confirm, RedirectAttributes redirect) {
        if (!(user instanceof Admin)) {
            return "redirect:/login?role=admin";
        }
        return ProfileActions.changePassword(dataManager, user, current, password, confirm, redirect, "/admin");
    }
}

// ---------------------------------------------------------------- GlobalExceptionHandler

/**
 * Last line of defence: any exception a controller did not handle is shown as a clear
 * message on error.html, never as a stack trace or the default error page.
 */
@ControllerAdvice
class GlobalExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler({InvalidInputException.class, DuplicateUserException.class, AuthenticationException.class})
    public ModelAndView userError(Exception e, HttpServletResponse response) {
        return page(HttpServletResponse.SC_BAD_REQUEST, "Please check your input", e.getMessage(), response);
    }

    @ExceptionHandler(NotFoundException.class)
    public ModelAndView notFound(NotFoundException e, HttpServletResponse response) {
        return page(HttpServletResponse.SC_NOT_FOUND, "Not found", e.getMessage(), response);
    }

    @ExceptionHandler(Exception.class)
    public ModelAndView anyError(Exception e, HttpServletResponse response) {
        if (e instanceof ErrorResponse) {
            // Spring's own errors (page not found, wrong method, bad parameter) keep their status
            int status = ((ErrorResponse) e).getStatusCode().value();
            return page(status, status == 404 ? "Page not found" : "Request not accepted",
                    status == 404 ? "There is no page at this address." : "The request could not be handled.", response);
        }
        LOG.error("Unexpected error", e);
        return page(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Something went wrong",
                "The app could not finish this request. Please go back and try again.", response);
    }

    private static ModelAndView page(int status, String title, String message, HttpServletResponse response) {
        response.setStatus(status);
        ModelAndView mav = new ModelAndView("error");
        mav.addObject("status", status);
        mav.addObject("title", title);
        mav.addObject("message", message);
        return mav;
    }
}
