package vn.rikkei.libra;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.libra.book.Book;
import vn.rikkei.libra.book.BookRepository;
import vn.rikkei.libra.loan.Loan;
import vn.rikkei.libra.loan.LoanRepository;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class LoanFeatureTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private BookRepository bookRepository;

    @Test
    void renewLoanShouldExtend7DaysTwiceThenRejectThirdAttempt() throws Exception {
        LocalDate initialDueDate = LocalDate.now().plusDays(9);

        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.dueDate").value(initialDueDate.plusDays(7).toString()))
                .andExpect(jsonPath("$.renewCount").value(1));

        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(initialDueDate.plusDays(14).toString()))
                .andExpect(jsonPath("$.renewCount").value(2));

        mvc.perform(post("/api/loans/1/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("RENEW_LIMIT"));
    }

    @Test
    void renewLoanShouldAllowDueTodayAndEnforceErrorPriority() throws Exception {
        LocalDate today = LocalDate.now();
        Book book = bookRepository.findById(1L).orElseThrow();

        Loan dueToday = new Loan();
        dueToday.setBook(book);
        dueToday.setReaderEmail("due.today@example.com");
        dueToday.setBorrowedAt(today.minusDays(14));
        dueToday.setDueDate(today);
        dueToday.setRenewCount(0);
        dueToday = loanRepository.save(dueToday);

        Loan overdueMaxRenew = new Loan();
        overdueMaxRenew.setBook(book);
        overdueMaxRenew.setReaderEmail("overdue@example.com");
        overdueMaxRenew.setBorrowedAt(today.minusDays(20));
        overdueMaxRenew.setDueDate(today.minusDays(1));
        overdueMaxRenew.setRenewCount(2);
        overdueMaxRenew = loanRepository.save(overdueMaxRenew);

        mvc.perform(post("/api/loans/{id}/renew", dueToday.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueDate").value(today.plusDays(7).toString()))
                .andExpect(jsonPath("$.renewCount").value(1));

        mvc.perform(post("/api/loans/9999/renew"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        mvc.perform(post("/api/loans/3/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("ALREADY_RETURNED"));

        mvc.perform(post("/api/loans/2/renew"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OVERDUE"));

        mvc.perform(post("/api/loans/{id}/renew", overdueMaxRenew.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OVERDUE"));
    }

    @Test
    void getReaderLoansShouldSortCalculateFeeFilterAndHandleEmptyOrInvalidStatus() throws Exception {
        mvc.perform(get("/api/readers/an.nguyen@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(2))
                .andExpect(jsonPath("$[0].bookId").value(2))
                .andExpect(jsonPath("$[0].bookTitle").value("Sherlock Holmes Toàn Tập"))
                .andExpect(jsonPath("$[0].returnedAt").value(nullValue()))
                .andExpect(jsonPath("$[0].status").value("OVERDUE"))
                .andExpect(jsonPath("$[0].overdueDays").value(6))
                .andExpect(jsonPath("$[0].lateFee").value(30000))
                .andExpect(jsonPath("$[1].id").value(1))
                .andExpect(jsonPath("$[1].status").value("ACTIVE"))
                .andExpect(jsonPath("$[1].overdueDays").value(0))
                .andExpect(jsonPath("$[1].lateFee").value(0));

        mvc.perform(get("/api/readers/an.nguyen@example.com/loans").param("status", "OVERDUE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(2));

        mvc.perform(get("/api/readers/binh.tran@example.com/loans").param("status", "RETURNED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(3))
                .andExpect(jsonPath("$[0].overdueDays").value(4))
                .andExpect(jsonPath("$[0].lateFee").value(20000));

        mvc.perform(get("/api/readers/nobody@example.com/loans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mvc.perform(get("/api/readers/an.nguyen@example.com/loans").param("status", "INVALID"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    @Test
    void getReaderLoansShouldHandleDueTodayEarlyReturnOnTimeReturnAndSameDueDateOrder() throws Exception {
        LocalDate today = LocalDate.now();
        Book book = bookRepository.findById(3L).orElseThrow();

        Loan returnedEarly = new Loan();
        returnedEarly.setBook(book);
        returnedEarly.setReaderEmail("edge.reader@example.com");
        returnedEarly.setBorrowedAt(today.minusDays(10));
        returnedEarly.setDueDate(today.plusDays(4));
        returnedEarly.setReturnedAt(today.minusDays(1));
        returnedEarly.setRenewCount(0);
        returnedEarly = loanRepository.save(returnedEarly);

        Loan returnedOnTime = new Loan();
        returnedOnTime.setBook(book);
        returnedOnTime.setReaderEmail("edge.reader@example.com");
        returnedOnTime.setBorrowedAt(today.minusDays(14));
        returnedOnTime.setDueDate(today);
        returnedOnTime.setReturnedAt(today);
        returnedOnTime.setRenewCount(0);
        returnedOnTime = loanRepository.save(returnedOnTime);

        Loan activeDueToday = new Loan();
        activeDueToday.setBook(book);
        activeDueToday.setReaderEmail("edge.reader@example.com");
        activeDueToday.setBorrowedAt(today.minusDays(14));
        activeDueToday.setDueDate(today);
        activeDueToday.setRenewCount(0);
        activeDueToday = loanRepository.save(activeDueToday);

        mvc.perform(get("/api/readers/edge.reader@example.com/loans").param("status", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].id").value(returnedOnTime.getId()))
                .andExpect(jsonPath("$[0].status").value("RETURNED"))
                .andExpect(jsonPath("$[0].overdueDays").value(0))
                .andExpect(jsonPath("$[0].lateFee").value(0))
                .andExpect(jsonPath("$[1].id").value(activeDueToday.getId()))
                .andExpect(jsonPath("$[1].status").value("ACTIVE"))
                .andExpect(jsonPath("$[1].overdueDays").value(0))
                .andExpect(jsonPath("$[1].lateFee").value(0))
                .andExpect(jsonPath("$[2].id").value(returnedEarly.getId()))
                .andExpect(jsonPath("$[2].status").value("RETURNED"))
                .andExpect(jsonPath("$[2].overdueDays").value(0))
                .andExpect(jsonPath("$[2].lateFee").value(0));
    }
}
