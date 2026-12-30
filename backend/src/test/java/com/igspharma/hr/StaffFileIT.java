package com.igspharma.hr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.hr.domain.Employee;
import com.igspharma.hr.domain.EmployeeRepository;
import com.igspharma.iam.RoleRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Fiche du personnel créée d'office avec chaque compte : contrat par défaut selon le profil, fiche « à compléter »
 * (compteur RH, rappel au titulaire), comptes IGS exclus, fiche existante sans compte reliée au lieu d'être doublée.
 */
class StaffFileIT extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired TenantRepository tenants;
    @Autowired RoleRepository roles;
    @Autowired EmployeeRepository employees;
    @Autowired JdbcTemplate jdbc;

    private <T> T sys(Supplier<T> action) {
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        return TenantContext.call(new TenantContext.State(demo.getId(), demo.getCode(), false, TenantContext.ActorType.SYSTEM,
                null, "test"), action);
    }

    private String owner() throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"tenantCode":"PH-DEMO","username":"titulaire","password":"demo1234","channel":"WEB"}
                """)).andExpect(status().isOk()).andReturn();
        return "Bearer " + mapper.readTree(r.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private UUID createUser(String bearer, String username, String first, String last, String phone, String role) throws Exception {
        String roleId = sys(() -> roles.findByCode(role).orElseThrow().getId().toString());
        MvcResult r = mvc.perform(post("/api/v1/users").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"username":"%s","firstName":"%s","lastName":"%s","phone":%s,"roleIds":["%s"]}
                        """.formatted(username, first, last, phone == null ? "null" : "\"" + phone + "\"", roleId))).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return UUID.fromString(mapper.readTree(r.getResponse().getContentAsString()).at("/user/id").asText());
    }

    private Optional<Employee> fileOf(UUID userId) {
        return sys(() -> employees.findByUserId(userId));
    }

    private long todo(String bearer) throws Exception {
        JsonNode n = mapper.readTree(mvc.perform(get("/api/v1/hr/todo").header("Authorization", bearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        return n.get("employeesToComplete").asLong();
    }

    private long reminders() {
        return sys(() -> jdbc.queryForObject("select count(*) from notifications where message_type = 'EMPLOYEE_TO_COMPLETE'", Long.class));
    }

    @Test
    void eachNewAccountGetsAStaffFileWithTheContractOfItsProfile() throws Exception {
        String owner = owner();
        long todoBefore = todo(owner);
        long remindersBefore = reminders();
        String n = String.format("%05d", System.nanoTime() % 100000);

        Employee cashier = fileOf(createUser(owner, "caisse.auto" + n, "Awa", "Diop" + n, "76 4" + n + "0", "CAISSIER")).orElseThrow();
        assertThat(cashier.getContractType()).isEqualTo("CDD");
        assertThat(cashier.getPosition()).isEqualTo("Caissier");
        assertThat(cashier.isToComplete()).isTrue();
        assertThat(cashier.isPharmacist()).isFalse();
        assertThat(cashier.fullName()).isEqualTo("Awa Diop" + n);

        Employee assistant = fileOf(createUser(owner, "assist.auto" + n, "Moussa", "Faye" + n, null, "ASSISTANT")).orElseThrow();
        assertThat(assistant.getContractType()).isEqualTo("CDI");
        assertThat(assistant.getPosition()).isEqualTo("Pharmacien assistant");

        Employee accountant = fileOf(createUser(owner, "compta.auto" + n, "Ndeye", "Fall" + n, null, "COMPTABLE")).orElseThrow();
        assertThat(accountant.getContractType()).isEqualTo("Contrat de prestation");

        Employee titulaire = fileOf(createUser(owner, "dr.auto" + n, "Cheikh", "Sy" + n, null, "TITULAIRE")).orElseThrow();
        assertThat(titulaire.getContractType()).isEqualTo("CDI");
        assertThat(titulaire.isPharmacist()).isTrue();
        assertThat(titulaire.getQualification()).isEqualTo("Docteur en pharmacie");

        // compte de l'équipe IGS : pas de fiche du personnel
        assertThat(fileOf(createUser(owner, "test.igs" + n, "Equipe", "IGS", null, "TITULAIRE"))).isEmpty();

        assertThat(todo(owner)).isEqualTo(todoBefore + 4);
        assertThat(reminders()).isGreaterThan(remindersBefore);

        // la RH enregistre la fiche : elle sort des fiches à compléter
        mvc.perform(put("/api/v1/hr/employees/" + cashier.getId()).header("Authorization", owner)
                .contentType(MediaType.APPLICATION_JSON).content("{\"hireDate\":\"2026-12-01\"}")).andExpect(status().isOk());
        assertThat(fileOf(cashier.getUserId()).orElseThrow().isToComplete()).isFalse();
        assertThat(todo(owner)).isEqualTo(todoBefore + 3);
    }

    /** Le titulaire corrige le nom et l'e-mail d'un compte (Administration › Utilisateurs) : la fiche RH suit, et l'inverse. */
    @Test
    void accountAndStaffFileStayInStep() throws Exception {
        String owner = owner();
        String n = String.format("%05d", System.nanoTime() % 100000);
        UUID user = createUser(owner, "sync.auto" + n, "Awa", "Ndiaye" + n, null, "CAISSIER");

        MvcResult r = mvc.perform(put("/api/v1/users/" + user).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"firstName\":\"Awa\",\"lastName\":\"Ndiaye Sarr" + n + "\",\"email\":\"awa" + n + "@example.com\",\"phone\":\"77 100 20 30\"}"))
                .andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(mapper.readTree(r.getResponse().getContentAsString()).get("email").asText()).isEqualTo("awa" + n + "@example.com");
        Employee file = fileOf(user).orElseThrow();
        assertThat(file.getLastName()).isEqualTo("Ndiaye Sarr" + n);
        assertThat(file.getEmail()).isEqualTo("awa" + n + "@example.com");
        assertThat(file.getPhone()).isEqualTo("77 100 20 30");

        // la RH corrige la fiche : le compte suit (nom, e-mail, téléphone), le login ne change pas
        mvc.perform(put("/api/v1/hr/employees/" + file.getId()).header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"lastName\":\"Sarr" + n + "\",\"email\":\"awa.sarr" + n + "@example.com\"}")).andExpect(status().isOk());
        JsonNode account = mapper.readTree(mvc.perform(get("/api/v1/users/" + user).header("Authorization", owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(account.get("lastName").asText()).isEqualTo("Sarr" + n);
        assertThat(account.get("email").asText()).isEqualTo("awa.sarr" + n + "@example.com");
        assertThat(account.get("username").asText()).isEqualTo("sync.auto" + n);
    }

    @Test
    void anExistingFileWithoutAccountIsLinkedInsteadOfDuplicated() throws Exception {
        String owner = owner();
        String n = String.format("%05d", System.nanoTime() % 100000);
        MvcResult made = mvc.perform(post("/api/v1/hr/employees").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
                .content("{\"firstName\":\"Fatou\",\"lastName\":\"Sarr" + n + "\",\"phone\":\"78 555 12 34\",\"contractType\":\"CDI\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID fileId = UUID.fromString(mapper.readTree(made.getResponse().getContentAsString()).get("id").asText());

        UUID user = createUser(owner, "fatou.sarr" + n, "Fatou", "Sarr" + n, "+221 78 555 12 34", "CAISSIER");
        Employee linked = fileOf(user).orElseThrow();
        assertThat(linked.getId()).isEqualTo(fileId);
        assertThat(linked.getContractType()).isEqualTo("CDI");
        assertThat(linked.isToComplete()).isFalse();
    }
}
