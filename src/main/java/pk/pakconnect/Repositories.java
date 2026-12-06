package pk.pakconnect;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/*
 * REPOSITORIES MODULE
 * Database access through interfaces. Spring Data writes the implementation of each
 * method automatically from its name or its @Query (abstraction through interfaces).
 */

/** Clients, lawyers and admins (one "users" table). */
interface UserRepository extends JpaRepository<User, String> {

    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    @Query("select l from Lawyer l order by l.name")
    List<Lawyer> findAllLawyers();

    @Query("select count(l) > 0 from Lawyer l where upper(l.barCouncilId) = upper(:barCouncilId)")
    boolean existsLawyerWithBarCouncilId(@Param("barCouncilId") String barCouncilId);

    @Query("select count(c) from Client c")
    long countClients();

    @Query("select c from Client c order by c.name")
    List<Client> findAllClients();

    @Query("select count(a) from Admin a")
    long countAdmins();

    /** Accounts registered with this mobile number (used by "forgot password"). */
    List<User> findByPhone(String phone);
}

/** Legal issues submitted by clients. */
interface LegalIssueRepository extends JpaRepository<LegalIssue, String> {

    List<LegalIssue> findByClientOrderByCreatedAtDesc(Client client);

    List<LegalIssue> findAllByOrderByCreatedAtDesc();

    void deleteByClient(Client client);
}

/** Consultation requests between clients and lawyers. */
interface ConsultationRequestRepository extends JpaRepository<ConsultationRequest, String> {

    List<ConsultationRequest> findByClientOrderByCreatedAtDesc(Client client);

    List<ConsultationRequest> findByLawyerOrderByCreatedAtDesc(Lawyer lawyer);

    List<ConsultationRequest> findByLawyerAndStatusOrderByCreatedAtDesc(Lawyer lawyer, RequestStatus status);

    long countByLawyerAndStatus(Lawyer lawyer, RequestStatus status);

    boolean existsByClientAndLawyerAndStatus(Client client, Lawyer lawyer, RequestStatus status);

    List<ConsultationRequest> findAllByOrderByCreatedAtDesc();

    long countByStatus(RequestStatus status);

    void deleteByClient(Client client);

    void deleteByLawyer(Lawyer lawyer);
}

/** Completed cases that lawyers add to their case record. */
interface CaseRecordRepository extends JpaRepository<CaseRecord, String> {

    List<CaseRecord> findByLawyerOrderByYearDecidedDescAddedAtDesc(Lawyer lawyer);

    void deleteByLawyer(Lawyer lawyer);
}
