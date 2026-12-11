package com.wedora.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.service.UserAccountDirectory;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class FakeAccountDirectory {

    private FakeAccountDirectory() {
    }

    public static void install(UserAccountDirectory directory, Map<UUID, UserAccountSnapshot> accounts) {
        when(directory.findByEmail(any())).thenAnswer(invocation -> accounts.values().stream()
                .filter(account -> account.email().equals(invocation.getArgument(0)))
                .findFirst());
        when(directory.findById(any())).thenAnswer(invocation ->
                Optional.ofNullable(accounts.get(invocation.getArgument(0))));
        when(directory.changePassword(any(), any(), any(), any())).thenAnswer(invocation -> {
            UUID userId = invocation.getArgument(0);
            UserAccountSnapshot account = accounts.get(userId);
            if (account == null || !account.passwordHash().equals(invocation.getArgument(1))) {
                return false;
            }
            accounts.put(userId, new UserAccountSnapshot(
                    account.userId(),
                    account.tenantId(),
                    account.email(),
                    account.fullName(),
                    invocation.getArgument(2),
                    account.role(),
                    account.active(),
                    account.tenantStatus(),
                    false));
            return true;
        });
    }
}
