package vn.mep.hr.internal.pin;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** PIN ở trạm của nhân viên ({@code /api/employees/{id}/pin}, ADR 0066); quyền kiểm ở {@link EmployeePinService}. */
@RestController
@Profile("api")
@RequestMapping("/api/employees/{employeeId}/pin")
public class EmployeePinController {

    private final EmployeePinService service;

    EmployeePinController(EmployeePinService service) {
        this.service = service;
    }

    /** {@code PUT} vì phản hồi của {@code POST} nằm lại 24 giờ trong bảng chống gửi trùng, mà PIN chỉ được hiện một lần. */
    @PutMapping
    public ResponseEntity<IssuedPinView> issue(@PathVariable UUID employeeId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new IssuedPinView(service.issue(employeeId)));
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID employeeId) {
        service.revoke(employeeId);
    }

    /** PIN vừa cấp, chỉ hiện ở phản hồi này. */
    public record IssuedPinView(String pin) {

        /** Không đưa PIN vào log. */
        @Override
        public String toString() {
            return "IssuedPinView[***]";
        }
    }
}
