package vn.mep.testsupport.security;

import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithSecurityContextFactory;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.PermissionGrant;

/** Dựng security context cho {@link WithMepUser}. */
final class WithMepUserSecurityContextFactory implements WithSecurityContextFactory<WithMepUser> {

    @Override
    public SecurityContext createSecurityContext(WithMepUser annotation) {
        Set<PermissionGrant> grants = Arrays.stream(annotation.permissions())
                .map(permission -> new PermissionGrant(permission, null))
                .collect(Collectors.toUnmodifiableSet());
        CurrentUser user = new CurrentUser(
                UUID.fromString(annotation.user()),
                UUID.fromString(annotation.tenant()),
                annotation.username(),
                annotation.username(),
                grants);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new MepAuthenticationToken(user));
        return context;
    }
}
