package com.wedora.modules.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wedora.common.api.ApiPaths;
import com.wedora.common.exception.ResourceNotFoundException;
import com.wedora.modules.auth.security.TenantAccessGuard;
import com.wedora.modules.customer.dto.UserAccountSnapshot;
import com.wedora.modules.customer.entity.TenantStatus;
import com.wedora.modules.customer.entity.UserRole;
import com.wedora.modules.customer.service.CustomerAccountService;
import com.wedora.modules.customer.service.UserAccountDirectory;
import com.wedora.support.FakeAccountDirectory;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tenant isolation, demonstrated with a tenant-owned resource that exists only in test sources (the real weddings,
 * invitations, guests and media do not exist yet). It follows the pattern real modules must use: the tenant comes from
 * the {@link TenantAccessGuard}, never from the request.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TenantOwnershipTests {

    private static final String ITEMS = ApiPaths.V1 + "/customer-test/items";
    private static final String PASSWORD = "Correct-Horse-9!";

    record Item(UUID id, UUID tenantId, String name) {
    }

    @TestConfiguration
    @RestController
    @RequestMapping(ITEMS)
    static class OwnedItemsController {

        static final Map<UUID, Item> STORE = new ConcurrentHashMap<>();

        private final TenantAccessGuard guard;

        OwnedItemsController(TenantAccessGuard guard) {
            this.guard = guard;
        }

        public record Rename(String name) {
        }

        @GetMapping("/{id}")
        public Map<String, Object> get(@PathVariable UUID id) {
            return view(owned(id));
        }

        @PutMapping("/{id}")
        public Map<String, Object> rename(@PathVariable UUID id, @RequestBody Rename request) {
            Item item = owned(id);
            Item renamed = new Item(item.id(), item.tenantId(), request.name());
            STORE.put(id, renamed);
            return view(renamed);
        }

        @GetMapping
        public List<Map<String, Object>> list() {
            UUID tenantId = guard.currentTenantId();
            return STORE.values().stream().filter(item -> item.tenantId().equals(tenantId)).map(OwnedItemsController::view).toList();
        }

        private Item owned(UUID id) {
            Item item = STORE.get(id);
            if (item == null) {
                throw new ResourceNotFoundException("Item not found.");
            }
            guard.requireOwnedByCurrentTenant(item.tenantId(), "Item");
            return item;
        }

        private static Map<String, Object> view(Item item) {
            return Map.of("id", item.id(), "name", item.name());
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private UserAccountDirectory directory;

    @MockitoBean
    private CustomerAccountService customerAccountService;

    private final Map<UUID, UserAccountSnapshot> accounts = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() {
        accounts.clear();
        OwnedItemsController.STORE.clear();
        FakeAccountDirectory.install(directory, accounts);
    }

    private record Customer(UserAccountSnapshot account, MockHttpSession session) {
        UUID tenantId() {
            return account.tenantId();
        }
    }

    private Customer customer(boolean mustChangePassword) throws Exception {
        String email = "customer-" + UUID.randomUUID() + "@example.com";
        UserAccountSnapshot account = new UserAccountSnapshot(UUID.randomUUID(), UUID.randomUUID(), email, "Customer",
                passwordEncoder.encode(PASSWORD), UserRole.CUSTOMER, true, TenantStatus.ACTIVE, mustChangePassword);
        accounts.put(account.userId(), account);
        MvcResult result = mockMvc.perform(post(ApiPaths.V1 + "/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return new Customer(account, (MockHttpSession) result.getRequest().getSession(false));
    }

    private static Item itemOf(Customer owner, String name) {
        Item item = new Item(UUID.randomUUID(), owner.tenantId(), name);
        OwnedItemsController.STORE.put(item.id(), item);
        return item;
    }

    @Test
    void aCustomerReadsAndChangesTheirOwnResources() throws Exception {
        Customer a = customer(false);
        Item item = itemOf(a, "A's item");

        mockMvc.perform(get(ITEMS + "/" + item.id()).session(a.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("A's item"));
        mockMvc.perform(put(ITEMS + "/" + item.id()).with(csrf()).session(a.session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"renamed\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("renamed"));
    }

    @Test
    void aCustomerCannotReadAnotherCustomersResourceAndLearnsNothingAboutIt() throws Exception {
        Customer a = customer(false);
        Customer b = customer(false);
        Item bItem = itemOf(b, "B's secret");

        MvcResult foreign = mockMvc.perform(get(ITEMS + "/" + bItem.id()).session(a.session()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andReturn();
        MvcResult missing = mockMvc.perform(get(ITEMS + "/" + UUID.randomUUID()).session(a.session()))
                .andExpect(status().isNotFound()).andReturn();

        assertThat(foreign.getResponse().getContentAsString()).doesNotContain("B's secret");
        String foreignBody = foreign.getResponse().getContentAsString();
        String missingBody = missing.getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(foreignBody, "$.detail")).isEqualTo(JsonPath.<String>read(missingBody, "$.detail"));
        assertThat(JsonPath.<Integer>read(foreignBody, "$.status")).isEqualTo(JsonPath.<Integer>read(missingBody, "$.status"));
        assertThat(JsonPath.<String>read(foreignBody, "$.title")).isEqualTo(JsonPath.<String>read(missingBody, "$.title"));
    }

    @Test
    void aCustomerCannotModifyAnotherCustomersResource() throws Exception {
        Customer a = customer(false);
        Customer b = customer(false);
        Item bItem = itemOf(b, "B's item");

        mockMvc.perform(put(ITEMS + "/" + bItem.id()).with(csrf()).session(a.session())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"hijacked\"}"))
                .andExpect(status().isNotFound());

        assertThat(OwnedItemsController.STORE.get(bItem.id()).name()).isEqualTo("B's item");
        mockMvc.perform(get(ITEMS + "/" + bItem.id()).session(b.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("B's item"));
    }

    @Test
    void tenantIdentifiersInTheRequestNeverChangeWhoOwnsOrSeesWhat() throws Exception {
        Customer a = customer(false);
        Customer b = customer(false);
        Item aItem = itemOf(a, "A's item");
        itemOf(b, "B's item");

        mockMvc.perform(get(ITEMS).session(a.session()).param("tenantId", b.tenantId().toString())
                        .param("customerId", b.tenantId().toString()).header("X-Tenant-Id", b.tenantId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("A's item"));

        mockMvc.perform(put(ITEMS + "/" + aItem.id()).with(csrf()).session(a.session())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"still A's\",\"tenantId\":\"" + b.tenantId() + "\"}"))
                .andExpect(status().isOk());
        assertThat(OwnedItemsController.STORE.get(aItem.id()).tenantId()).isEqualTo(a.tenantId());
        mockMvc.perform(get(ITEMS + "/" + aItem.id()).session(b.session())).andExpect(status().isNotFound());
    }

    @Test
    void guessingOrEnumeratingIdentifiersFindsNothing() throws Exception {
        Customer a = customer(false);
        Customer b = customer(false);
        for (int i = 0; i < 5; i++) {
            itemOf(b, "B item " + i);
        }

        for (UUID id : OwnedItemsController.STORE.keySet()) {
            mockMvc.perform(get(ITEMS + "/" + id).session(a.session())).andExpect(status().isNotFound());
        }
        mockMvc.perform(get(ITEMS).session(a.session())).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void administratorsAnonymousUsersAndRestrictedCustomersAreKeptOutOfCustomerData() throws Exception {
        Customer a = customer(false);
        Item item = itemOf(a, "A's item");
        String adminEmail = "admin-" + UUID.randomUUID() + "@example.com";
        UserAccountSnapshot admin = new UserAccountSnapshot(UUID.randomUUID(), null, adminEmail, "Admin",
                passwordEncoder.encode(PASSWORD), UserRole.ADMIN, true, null, false);
        accounts.put(admin.userId(), admin);
        MvcResult adminLogin = mockMvc.perform(post(ApiPaths.V1 + "/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + adminEmail + "\",\"password\":\"" + PASSWORD + "\"}")).andReturn();
        MockHttpSession adminSession = (MockHttpSession) adminLogin.getRequest().getSession(false);
        Customer restricted = customer(true);
        Item restrictedItem = itemOf(restricted, "restricted customer's item");

        mockMvc.perform(get(ITEMS + "/" + item.id()).session(adminSession)).andExpect(status().isForbidden());
        mockMvc.perform(get(ITEMS + "/" + item.id())).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ITEMS + "/" + restrictedItem.id()).session(restricted.session())).andExpect(status().isForbidden());
    }
}
