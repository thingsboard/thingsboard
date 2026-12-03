// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import org.awaitility.Awaitility;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.audit.AuditLog;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.page.SortOrder;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.dao.variable.VariableDao;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DaoSqlTest
public class VariableControllerTest extends AbstractControllerTest {

    private static final TypeReference<PageData<Variable>> PAGE_DATA_VARIABLE_TYPE_REF = new TypeReference<>() {};
    private static final TypeReference<Map<String, String>> MAP_TYPE_REF = new TypeReference<>() {};

    @Autowired
    private VariableDao variableDao;

    @Before
    public void setUp() throws Exception {
        loginTenantAdmin();
    }

    @Test
    public void testSaveFindUpdateDeleteVariable() throws Exception {
        PageData<Variable> pageData = doGetTypedWithPageLink("/api/variables?", PAGE_DATA_VARIABLE_TYPE_REF, new PageLink(10, 0));
        assertThat(pageData.getData()).isEmpty();
        assertThat(doGetTyped("/api/variables/values", MAP_TYPE_REF)).isEmpty();

        Variable saved = doPost("/api/variable", constructVariable("api.base-url", "https://qa.example.com", "QA backend"), Variable.class);
        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getId().getEntityType()).isEqualTo(EntityType.VARIABLE);
        assertThat(saved.getCreatedTime()).isPositive();
        assertThat(saved.getTenantId()).isEqualTo(tenantId);
        assertThat(saved.getName()).isEqualTo("api.base-url");
        assertThat(saved.getValue()).isEqualTo("https://qa.example.com");
        assertThat(saved.getDescription()).isEqualTo("QA backend");

        JsonNode json = doGet("/api/variable/" + saved.getId().getId(), JsonNode.class);
        assertThat(json.get("id").get("entityType").asText()).isEqualTo("VARIABLE");
        assertThat(json.get("id").get("id").asText()).isEqualTo(saved.getId().getId().toString());
        assertThat(json.get("tenantId").get("entityType").asText()).isEqualTo("TENANT");

        Variable found = doGet("/api/variable/" + saved.getId().getId(), Variable.class);
        assertThat(found).isEqualTo(saved);

        pageData = doGetTypedWithPageLink("/api/variables?", PAGE_DATA_VARIABLE_TYPE_REF, new PageLink(10, 0));
        assertThat(pageData.getData()).containsExactly(saved);
        assertThat(doGetTyped("/api/variables/values", MAP_TYPE_REF)).isEqualTo(Map.of("api.base-url", "https://qa.example.com"));

        // update: value, description and name, the values cache must be refreshed
        saved.setValue("https://prod.example.com");
        saved.setDescription(null);
        saved.setName("api.url");
        Variable updated = doPost("/api/variable", saved, Variable.class);
        assertThat(updated.getId()).isEqualTo(saved.getId());
        assertThat(updated.getValue()).isEqualTo("https://prod.example.com");
        assertThat(updated.getDescription()).isNull();
        assertThat(doGet("/api/variable/" + saved.getId().getId(), Variable.class)).isEqualTo(updated);
        assertThat(doGetTyped("/api/variables/values", MAP_TYPE_REF)).isEqualTo(Map.of("api.url", "https://prod.example.com"));

        doDelete("/api/variable/" + saved.getId().getId()).andExpect(status().isOk());
        doGet("/api/variable/" + saved.getId().getId()).andExpect(status().isNotFound());
        assertThat(doGetTyped("/api/variables/values", MAP_TYPE_REF)).isEmpty();
    }

    @Test
    public void testVariableActions_auditLogged() throws Exception {
        Variable saved = doPost("/api/variable", constructVariable("audited", "1", null), Variable.class);
        saved.setValue("2");
        doPost("/api/variable", saved, Variable.class);
        doDelete("/api/variable/" + saved.getId().getId()).andExpect(status().isOk());

        Awaitility.await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> {
            PageData<AuditLog> auditLogs = doGetTypedWithPageLink("/api/audit/logs?", new TypeReference<>() {}, new PageLink(100));
            assertThat(auditLogs.getData())
                    .filteredOn(auditLog -> saved.getId().equals(auditLog.getEntityId()))
                    .extracting(AuditLog::getActionType)
                    .containsExactlyInAnyOrder(ActionType.ADDED, ActionType.UPDATED, ActionType.DELETED);
        });
    }

    @Test
    public void testFindVariables_textSearchAndPaging() throws Exception {
        for (int i = 0; i < 5; i++) {
            doPost("/api/variable", constructVariable("site." + i, "v" + i, null), Variable.class);
        }
        doPost("/api/variable", constructVariable("other", "x", null), Variable.class);

        PageData<Variable> page = doGetTypedWithPageLink("/api/variables?", PAGE_DATA_VARIABLE_TYPE_REF,
                new PageLink(2, 0, "site", new SortOrder("name")));
        assertThat(page.getTotalElements()).isEqualTo(5);
        assertThat(page.getData()).extracting(Variable::getName).containsExactly("site.0", "site.1");
        assertThat(page.hasNext()).isTrue();

        assertThat(doGetTyped("/api/variables/values", MAP_TYPE_REF)).hasSize(6).containsEntry("site.3", "v3").containsEntry("other", "x");
    }

    @Test
    public void testSaveVariable_nameValidation() throws Exception {
        String invalidNameMsg = "Variable name is invalid";
        for (String name : List.of("Upper", ".dot", "_under", "-dash", "0digit", "2", "has space", "a}", "a".repeat(256))) {
            doPost("/api/variable", constructVariable(name, "v", null))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message", containsString(name.length() > 255 ? "name length must be equal or less than 255" : invalidNameMsg)));
        }
        doPost("/api/variable", constructVariable(null, "v", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("name must not be blank")));
        doPost("/api/variable", constructVariable("ok", null, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("value must not be null")));
        doPost("/api/variable", constructVariable("ok", "x".repeat(10001), null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("value length must be equal or less than 10000")));
        doPost("/api/variable", constructVariable("ok", "v", "d".repeat(1025)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("description length must be equal or less than 1024")));

        // boundary values are accepted, an empty value is a valid value
        doPost("/api/variable", constructVariable("a".repeat(255), "x".repeat(10000), "d".repeat(1024)), Variable.class);
        Variable empty = doPost("/api/variable", constructVariable("a0.a_b-c", "", null), Variable.class);
        assertThat(empty.getValue()).isEmpty();
    }

    @Test
    public void testSaveVariable_nameUniqueness() throws Exception {
        Variable first = doPost("/api/variable", constructVariable("dup", "1", null), Variable.class);
        doPost("/api/variable", constructVariable("dup", "2", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("Variable with such name already exists!")));

        Variable second = doPost("/api/variable", constructVariable("dup2", "2", null), Variable.class);
        second.setName("dup");
        doPost("/api/variable", second)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("Variable with such name already exists!")));

        // saving under its own name is fine
        first.setValue("11");
        assertThat(doPost("/api/variable", first, Variable.class).getValue()).isEqualTo("11");

        // the same name is allowed in another tenant
        loginDifferentTenant();
        Variable otherTenant = doPost("/api/variable", constructVariable("dup", "other", null), Variable.class);
        assertThat(otherTenant.getTenantId()).isEqualTo(differentTenantId);
        assertThat(doGetTyped("/api/variables/values", MAP_TYPE_REF)).isEqualTo(Map.of("dup", "other"));
    }

    @Test
    public void testUpdateNonExistingVariable_notFound() throws Exception {
        Variable variable = constructVariable("ghost", "v", null);
        variable.setId(new VariableId(UUID.randomUUID()));
        doPost("/api/variable", variable).andExpect(status().isNotFound());
        doGet("/api/variable/" + UUID.randomUUID()).andExpect(status().isNotFound());
        doDelete("/api/variable/" + UUID.randomUUID()).andExpect(status().isNotFound());
    }

    @Test
    public void testDifferentTenantCannotAccessVariable() throws Exception {
        Variable saved = doPost("/api/variable", constructVariable("private", "v", null), Variable.class);

        loginDifferentTenant();
        doGet("/api/variable/" + saved.getId().getId()).andExpect(status().isForbidden());
        doDelete("/api/variable/" + saved.getId().getId()).andExpect(status().isForbidden());
        saved.setValue("hijacked");
        doPost("/api/variable", saved).andExpect(status().isForbidden());
        assertThat(doGetTyped("/api/variables/values", MAP_TYPE_REF)).isEmpty();
        assertThat(doGetTypedWithPageLink("/api/variables?", PAGE_DATA_VARIABLE_TYPE_REF, new PageLink(10, 0)).getData()).isEmpty();
    }

    @Test
    public void testCustomerUserCannotManageVariables() throws Exception {
        Variable saved = doPost("/api/variable", constructVariable("managed", "v", null), Variable.class);

        loginCustomerUser();
        doGet("/api/variables?pageSize=10&page=0").andExpect(status().isForbidden());
        doGet("/api/variables/values").andExpect(status().isForbidden());
        doGet("/api/variable/" + saved.getId().getId()).andExpect(status().isForbidden());
        doPost("/api/variable", constructVariable("new", "v", null)).andExpect(status().isForbidden());
        doDelete("/api/variable/" + saved.getId().getId()).andExpect(status().isForbidden());

        loginSysAdmin();
        doGet("/api/variables?pageSize=10&page=0").andExpect(status().isForbidden());
        doGet("/api/variables/values").andExpect(status().isForbidden());
    }

    @Test
    public void testGetDashboardVariables() throws Exception {
        doPost("/api/variable", constructVariable("api.url", "https://qa.example.com", null), Variable.class);
        doPost("/api/variable", constructVariable("site", "QA", null), Variable.class);
        doPost("/api/variable", constructVariable("port", "8080", null), Variable.class);
        doPost("/api/variable", constructVariable("unused", "secret-ish", null), Variable.class);
        doPost("/api/variable", constructVariable("outside", "not in settings", null), Variable.class);

        Dashboard dashboard = saveDashboard("Variables dashboard", null);

        Map<String, String> values = doGetTyped("/api/dashboard/" + dashboard.getUuidId() + "/variables", MAP_TYPE_REF);
        assertThat(values).isEqualTo(Map.of(
                "api.url", "https://qa.example.com",
                "site", "QA",
                "port", "8080"));

        // values follow the current variable values
        Variable site = doGetTypedWithPageLink("/api/variables?", PAGE_DATA_VARIABLE_TYPE_REF, new PageLink(10, 0, "site")).getData().get(0);
        site.setValue("PROD");
        doPost("/api/variable", site, Variable.class);
        assertThat(doGetTyped("/api/dashboard/" + dashboard.getUuidId() + "/variables", MAP_TYPE_REF)).containsEntry("site", "PROD");

        // a dashboard without placeholders gets an empty object
        Dashboard plain = new Dashboard();
        plain.setTitle("Plain");
        plain = doPost("/api/dashboard", plain, Dashboard.class);
        assertThat(doGetTyped("/api/dashboard/" + plain.getUuidId() + "/variables", MAP_TYPE_REF)).isEmpty();

        doGet("/api/dashboard/" + UUID.randomUUID() + "/variables").andExpect(status().isNotFound());

        // another tenant cannot read it
        loginDifferentTenant();
        doGet("/api/dashboard/" + dashboard.getUuidId() + "/variables").andExpect(status().isForbidden());
    }

    @Test
    public void testGetDashboardVariables_customerUsers() throws Exception {
        doPost("/api/variable", constructVariable("site", "QA", null), Variable.class);

        Dashboard customerDashboard = saveDashboard("Customer dashboard", customerId);
        Dashboard tenantDashboard = saveDashboard("Tenant dashboard", null);

        // the customer administrator can open the customer dashboard, so it gets the variables it references
        loginCustomerAdminUser();
        doGet("/api/dashboard/" + customerDashboard.getUuidId()).andExpect(status().isOk());
        assertThat(doGetTyped("/api/dashboard/" + customerDashboard.getUuidId() + "/variables", MAP_TYPE_REF))
                .isEqualTo(Map.of("site", "QA"));
        // ...but it cannot browse the variables directly
        doGet("/api/variables/values").andExpect(status().isForbidden());

        // no access to the dashboard means no access to its variables
        doGet("/api/dashboard/" + tenantDashboard.getUuidId()).andExpect(status().isForbidden());
        doGet("/api/dashboard/" + tenantDashboard.getUuidId() + "/variables").andExpect(status().isForbidden());

        // a customer user without permission on dashboards
        loginCustomerUser();
        doGet("/api/dashboard/" + customerDashboard.getUuidId()).andExpect(status().isForbidden());
        doGet("/api/dashboard/" + customerDashboard.getUuidId() + "/variables").andExpect(status().isForbidden());
    }

    @Test
    public void testGetDashboardVariables_publicDashboard() throws Exception {
        doPost("/api/variable", constructVariable("site", "QA", null), Variable.class);
        doPost("/api/variable", constructVariable("api.url", "https://qa.example.com", null), Variable.class);

        EntityGroup dashboardGroup = new EntityGroup();
        dashboardGroup.setName("Public variables dashboards");
        dashboardGroup.setType(EntityType.DASHBOARD);
        dashboardGroup.setOwnerId(tenantId);
        dashboardGroup = doPost("/api/entityGroup", dashboardGroup, EntityGroup.class);

        Dashboard dashboard = saveDashboard("Public dashboard", null);
        Dashboard privateDashboard = saveDashboard("Private dashboard", null);
        doPost("/api/entityGroup/" + dashboardGroup.getId() + "/addEntities", List.of(dashboard.getUuidId().toString()));
        doPost("/api/entityGroup/" + dashboardGroup.getUuidId() + "/makePublic").andExpect(status().isOk());
        EntityGroup publicGroup = doGet("/api/entityGroup/" + dashboardGroup.getUuidId(), EntityGroup.class);
        String publicCustomerId = publicGroup.getAdditionalInfo().get("publicCustomerId").asText();
        assertThat(publicCustomerId).isNotEmpty();

        resetTokens();
        JsonNode tokens = doPost("/api/auth/login/public", JacksonUtil.toJsonNode("{\"publicId\": \"" + publicCustomerId + "\"}"), JsonNode.class);
        this.token = tokens.get("token").asText();

        assertThat(doGetTyped("/api/dashboard/" + dashboard.getUuidId() + "/variables", MAP_TYPE_REF))
                .isEqualTo(Map.of("site", "QA", "api.url", "https://qa.example.com"));
        doGet("/api/dashboard/" + privateDashboard.getUuidId() + "/variables").andExpect(status().isForbidden());
        // the public user cannot browse variables directly
        doGet("/api/variables/values").andExpect(status().isForbidden());
        doGet("/api/variables?pageSize=10&page=0").andExpect(status().isForbidden());
    }

    @Test
    public void testVariablesDeletedWithTenant() throws Exception {
        loginDifferentTenant();
        Variable saved = doPost("/api/variable", constructVariable("doomed", "v", null), Variable.class);
        TenantId otherTenantId = differentTenantId;
        assertThat(variableDao.findById(otherTenantId, saved.getId().getId())).isNotNull();

        deleteDifferentTenant();

        Awaitility.await().atMost(30, TimeUnit.SECONDS)
                .until(() -> variableDao.findById(otherTenantId, saved.getId().getId()) == null);
        assertThat(variableDao.findAllByTenantId(otherTenantId)).isEmpty();
    }

    private Dashboard saveDashboard(String title, CustomerId customerId) {
        Dashboard dashboard = new Dashboard();
        dashboard.setTitle(title);
        if (customerId != null) {
            dashboard.setCustomerId(customerId);
        }
        dashboard.setConfiguration(JacksonUtil.toJsonNode("""
                {
                  "description": "${tbvar:outside}",
                  "widgets": {
                    "w1": {
                      "typeFullFqn": "system.cards.html_card",
                      "config": {
                        "title": "${tbvar:outside}",
                        "settings": {
                          "url": "${tbvar:api.url}",
                          "nested": {"list": ["Site: ${tbvar:site}", {"deep": "${tbvar:site}:${tbvar:port}"}], "num": 1}
                        }
                      }
                    },
                    "w2": {
                      "config": {
                        "settings": {"text": "${tbvar:undefined.name} and ${tbvar:Invalid}"}
                      }
                    }
                  },
                  "states": {"default": {"name": "${tbvar:outside}"}}
                }
                """));
        return doPost("/api/dashboard", dashboard, Dashboard.class);
    }

    private static Variable constructVariable(String name, String value, String description) {
        Variable variable = new Variable();
        variable.setName(name);
        variable.setValue(value);
        variable.setDescription(description);
        return variable;
    }

}
