// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.controller;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.DashboardId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.common.data.variable.VariablePlaceholders;
import org.thingsboard.server.config.annotations.ApiOperation;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.entitiy.variable.TbVariableService;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.thingsboard.server.controller.ControllerConstants.DASHBOARD_ID_PARAM_DESCRIPTION;
import static org.thingsboard.server.controller.ControllerConstants.NEW_LINE;
import static org.thingsboard.server.controller.ControllerConstants.PAGE_DATA_PARAMETERS;
import static org.thingsboard.server.controller.ControllerConstants.PAGE_NUMBER_DESCRIPTION;
import static org.thingsboard.server.controller.ControllerConstants.PAGE_SIZE_DESCRIPTION;
import static org.thingsboard.server.controller.ControllerConstants.SORT_ORDER_DESCRIPTION;
import static org.thingsboard.server.controller.ControllerConstants.SORT_PROPERTY_DESCRIPTION;
import static org.thingsboard.server.controller.ControllerConstants.TENANT_AUTHORITY_PARAGRAPH;
import static org.thingsboard.server.controller.ControllerConstants.TENANT_OR_CUSTOMER_AUTHORITY_PARAGRAPH;
import static org.thingsboard.server.controller.ControllerConstants.UUID_WIKI_LINK;
import static org.thingsboard.server.controller.ControllerConstants.VARIABLE_TEXT_SEARCH_DESCRIPTION;

@Slf4j
@RestController
@TbCoreComponent
@RequestMapping("/api")
@RequiredArgsConstructor
public class VariableController extends BaseController {

    public static final String VARIABLE_ID = "variableId";
    private static final String DASHBOARD_ID = "dashboardId";
    static final int MAX_NAMES_PER_REQUEST = 100;
    private static final String VARIABLE_ID_PARAM_DESCRIPTION = "A string value representing the variable id. For example, '784f394c-42b6-435a-983c-b7beff2784f9'";

    private final TbVariableService tbVariableService;

    @ApiOperation(value = "Save or Update Variable (saveVariable)",
            notes = "Create or update the Variable. When creating variable, platform generates Variable Id as " + UUID_WIKI_LINK +
                    "The newly created Variable Id will be present in the response. " +
                    "Specify existing Variable Id to update the variable. " +
                    "Referencing non-existing Variable Id will cause 'Not Found' error." + NEW_LINE +
                    "Variable name is unique in the scope of tenant, must start with a lowercase latin letter and " +
                    "may contain only lowercase latin letters, digits, '.', '_' and '-'. " +
                    "Dashboards reference the variable from widget settings with the '${tbvar:name}' placeholder." + TENANT_AUTHORITY_PARAGRAPH)
    @PreAuthorize("hasAuthority('TENANT_ADMIN')")
    @PostMapping(value = "/variable")
    public Variable saveVariable(@Parameter(description = "A JSON value representing the Variable.", required = true)
                                 @RequestBody Variable variable) throws Exception {
        variable.setTenantId(getTenantId());
        checkEntity(variable.getId(), variable, Resource.VARIABLE);
        return tbVariableService.save(variable, getCurrentUser());
    }

    @ApiOperation(value = "Get Variable by Id (getVariableById)", notes = "Fetch the Variable object based on the provided Variable Id." + TENANT_AUTHORITY_PARAGRAPH)
    @PreAuthorize("hasAuthority('TENANT_ADMIN')")
    @GetMapping(value = "/variable/{variableId}")
    public Variable getVariableById(@Parameter(description = VARIABLE_ID_PARAM_DESCRIPTION, required = true)
                                    @PathVariable(VARIABLE_ID) String strVariableId) throws ThingsboardException {
        checkParameter(VARIABLE_ID, strVariableId);
        VariableId variableId = new VariableId(toUUID(strVariableId));
        return checkVariableId(variableId, Operation.READ);
    }

    @ApiOperation(value = "Delete Variable (deleteVariable)",
            notes = "Deletes the Variable. Referencing non-existing Variable Id will cause an error." + TENANT_AUTHORITY_PARAGRAPH)
    @PreAuthorize("hasAuthority('TENANT_ADMIN')")
    @DeleteMapping(value = "/variable/{variableId}")
    @ResponseStatus(value = HttpStatus.OK)
    public void deleteVariable(@Parameter(description = VARIABLE_ID_PARAM_DESCRIPTION, required = true)
                               @PathVariable(VARIABLE_ID) String strVariableId) throws ThingsboardException {
        checkParameter(VARIABLE_ID, strVariableId);
        VariableId variableId = new VariableId(toUUID(strVariableId));
        Variable variable = checkVariableId(variableId, Operation.DELETE);
        tbVariableService.delete(variable, getCurrentUser());
    }

    @ApiOperation(value = "Get Tenant Variables (getVariables)",
            notes = "Returns a page of variables owned by tenant. " + PAGE_DATA_PARAMETERS + TENANT_AUTHORITY_PARAGRAPH)
    @PreAuthorize("hasAuthority('TENANT_ADMIN')")
    @GetMapping(value = "/variables", params = {"pageSize", "page"})
    public PageData<Variable> getVariables(@Parameter(description = PAGE_SIZE_DESCRIPTION, required = true)
                                           @RequestParam int pageSize,
                                           @Parameter(description = PAGE_NUMBER_DESCRIPTION, required = true)
                                           @RequestParam int page,
                                           @Parameter(description = VARIABLE_TEXT_SEARCH_DESCRIPTION)
                                           @RequestParam(required = false) String textSearch,
                                           @Parameter(description = SORT_PROPERTY_DESCRIPTION, schema = @Schema(allowableValues = {"createdTime", "name", "value", "description"}))
                                           @RequestParam(required = false) String sortProperty,
                                           @Parameter(description = SORT_ORDER_DESCRIPTION, schema = @Schema(allowableValues = {"ASC", "DESC"}))
                                           @RequestParam(required = false) String sortOrder) throws ThingsboardException {
        accessControlService.checkPermission(getCurrentUser(), Resource.VARIABLE, Operation.READ);
        PageLink pageLink = createPageLink(pageSize, page, textSearch, sortProperty, sortOrder);
        return checkNotNull(variableService.findVariablesByTenantId(getTenantId(), pageLink));
    }

    @ApiOperation(value = "Get Tenant Variable values (getVariableValues)",
            notes = "Returns the values of the requested variables owned by tenant as a JSON object, keyed by variable name. " +
                    "Names of non-existing variables and invalid names are left out. At most " + MAX_NAMES_PER_REQUEST +
                    " names per request." + TENANT_AUTHORITY_PARAGRAPH)
    @PreAuthorize("hasAuthority('TENANT_ADMIN')")
    @GetMapping(value = "/variables/values")
    public Map<String, String> getVariableValues(@Parameter(description = "Comma-separated list of variable names.", required = true)
                                                 @RequestParam(value = "names", required = false) Set<String> names) throws ThingsboardException {
        accessControlService.checkPermission(getCurrentUser(), Resource.VARIABLE, Operation.READ);
        // Checked here rather than by Spring, which would answer a missing parameter with a 500
        if (names == null || names.stream().allMatch(StringUtils::isBlank)) {
            throw new ThingsboardException("Parameter 'names' is required!", ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
        if (names.size() > MAX_NAMES_PER_REQUEST) {
            throw new ThingsboardException("At most " + MAX_NAMES_PER_REQUEST + " variable names can be requested at once!",
                    ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
        Set<String> validNames = names.stream().filter(VariablePlaceholders::isValidName).collect(Collectors.toSet());
        return new TreeMap<>(variableService.findValuesByNames(getTenantId(), validNames));
    }

    @ApiOperation(value = "Get Dashboard Variable values (getDashboardVariableValues)",
            notes = "Returns the values of the tenant variables referenced from the widget settings of the dashboard " +
                    "with '${tbvar:name}' placeholders, as a JSON object keyed by variable name. " +
                    "Placeholders outside of widget settings and names of non-existing variables are ignored. " +
                    "At most " + MAX_NAMES_PER_REQUEST + " names are resolved, the first ones in dashboard order. " +
                    "Requires only read access to the dashboard, so it is available to every user able to open it, " +
                    "including public dashboard viewers. " +
                    "Variable values are not secret: a user who can edit any dashboard of the tenant, including a " +
                    "customer-owned one, can add a placeholder for any variable name to its widget settings and read " +
                    "that value. Store passwords, tokens and keys in Secret storage instead." + TENANT_OR_CUSTOMER_AUTHORITY_PARAGRAPH)
    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping(value = "/dashboard/{dashboardId}/variables/values")
    public Map<String, String> getDashboardVariableValues(@Parameter(description = DASHBOARD_ID_PARAM_DESCRIPTION, required = true)
                                                          @PathVariable(DASHBOARD_ID) String strDashboardId) throws ThingsboardException {
        checkParameter(DASHBOARD_ID, strDashboardId);
        // Deliberately no Resource.VARIABLE check: whoever may open the dashboard may see the values it references.
        Dashboard dashboard = checkDashboardId(new DashboardId(toUUID(strDashboardId)), Operation.READ);
        Set<String> names = VariablePlaceholders.findInWidgetSettings(dashboard.getConfiguration());
        if (names.isEmpty()) {
            return Map.of();
        }
        if (names.size() > MAX_NAMES_PER_REQUEST) {
            // Dashboard editors choose the names, so the work per request is bounded the same way as for /variables/values.
            log.debug("[{}] Dashboard [{}] references {} variable names, resolving the first {}", dashboard.getTenantId(),
                    dashboard.getId(), names.size(), MAX_NAMES_PER_REQUEST);
            names = names.stream().limit(MAX_NAMES_PER_REQUEST).collect(Collectors.toCollection(LinkedHashSet::new));
        }
        return new TreeMap<>(variableService.findValuesByNames(dashboard.getTenantId(), names));
    }

}
