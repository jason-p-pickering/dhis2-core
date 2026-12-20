/*
 * Copyright (c) 2004-2026, University of Oslo
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 * list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 * this list of conditions and the following disclaimer in the documentation
 * and/or other materials provided with the distribution.
 *
 * 3. Neither the name of the copyright holder nor the names of its contributors 
 * may be used to endorse or promote products derived from this software without
 * specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE LIABLE FOR
 * ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON
 * ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package org.hisp.dhis.webapi.controller;

import static org.hisp.dhis.test.config.QueryCountDataSourceProxy.countCapturedSqlMatching;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import org.hisp.dhis.common.IdentifiableObjectManager;
import org.hisp.dhis.dataset.DataSet;
import org.hisp.dhis.http.HttpClientAdapter.HttpResponse;
import org.hisp.dhis.http.HttpStatus;
import org.hisp.dhis.jsontree.JsonObject;
import org.hisp.dhis.organisationunit.OrganisationUnit;
import org.hisp.dhis.organisationunit.OrganisationUnitGroup;
import org.hisp.dhis.period.PeriodType;
import org.hisp.dhis.period.PeriodTypeEnum;
import org.hisp.dhis.program.Program;
import org.hisp.dhis.test.config.QueryCountDataSourceProxy;
import org.hisp.dhis.test.webapi.PostgresControllerIntegrationTestBase;
import org.hisp.dhis.test.webapi.json.domain.JsonStats;
import org.hisp.dhis.test.webapi.json.domain.JsonTypeReport;
import org.hisp.dhis.test.webapi.json.domain.JsonWebMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Transactional;

/**
 * The requests that the org unit form of the maintenance app makes when it saves the programs, data
 * sets and groups of an org unit. Each changes one row of a join table, so none may load the org
 * units of the program, data set or group: on large instances these sets have 100,000s of members.
 *
 * @author Jason P. Pickering <jason@dhis2.org>
 */
@Transactional
@ContextConfiguration(classes = {QueryCountDataSourceProxy.class})
class OrganisationUnitFormCollectionItemsControllerTest
    extends PostgresControllerIntegrationTestBase {

  /**
   * Only the statements that load the members of a set select from the aliased join table
   * (Hibernate derives the alias from the role name). Deletes have no alias, and the membership
   * check of an unloaded set selects from the owner and joins the join table.
   */
  private static final List<String> MEMBER_LOADS =
      List.of(
          "from program_organisationunits organisati",
          "from datasetsource sources",
          "from orgunitgroupmembers members");

  @Autowired private IdentifiableObjectManager manager;

  /** Assigned to the program, the data set and the group. */
  private String assigned;

  /** Assigned to none of them. */
  private String unassigned;

  private String program;
  private String dataSet;
  private String group;

  @BeforeEach
  void setUp() {
    OrganisationUnit a = createOrganisationUnit('A');
    OrganisationUnit b = createOrganisationUnit('B');
    OrganisationUnit z = createOrganisationUnit('Z');
    List.of(a, b, z).forEach(manager::save);

    Program p = createProgram('A');
    p.setOrganisationUnits(Set.of(a, b));
    manager.save(p);
    DataSet ds = createDataSet('A', PeriodType.getPeriodType(PeriodTypeEnum.MONTHLY));
    ds.addOrganisationUnits(Set.of(a, b));
    manager.save(ds);
    OrganisationUnitGroup g = createOrganisationUnitGroup('A');
    g.setMembers(Set.of(a, b));
    manager.save(g);

    assigned = a.getUid();
    unassigned = z.getUid();
    program = p.getUid();
    dataSet = ds.getUid();
    group = g.getUid();
  }

  /** Request, whether it adds, the org unit it changes, and the expected assignments after it. */
  static Stream<Arguments> formRequests() {
    return Stream.of(
        form(
            "remove program, program side",
            false,
            true,
            t -> t.DELETE("/programs/" + t.program + "/organisationUnits/" + t.assigned),
            false,
            true,
            true),
        form(
            "remove program, org unit side",
            false,
            true,
            t -> t.DELETE("/organisationUnits/" + t.assigned + "/programs/" + t.program),
            false,
            true,
            true),
        form(
            "add program, org unit side",
            true,
            false,
            t ->
                t.POST(
                    "/organisationUnits/" + t.unassigned + "/programs",
                    "{'additions':[{'id':'" + t.program + "'}],'deletions':[]}"),
            true,
            false,
            false),
        form(
            "add program, program side",
            true,
            false,
            t -> t.POST("/programs/" + t.program + "/organisationUnits/" + t.unassigned),
            true,
            false,
            false),
        form(
            "remove data set, org unit side",
            false,
            true,
            t -> t.DELETE("/organisationUnits/" + t.assigned + "/dataSets/" + t.dataSet),
            true,
            false,
            true),
        form(
            "add data set, org unit side",
            true,
            false,
            t -> t.POST("/organisationUnits/" + t.unassigned + "/dataSets/" + t.dataSet),
            false,
            true,
            false),
        form(
            "remove group, group side",
            false,
            true,
            t ->
                t.DELETE("/organisationUnitGroups/" + t.group + "/organisationUnits/" + t.assigned),
            true,
            true,
            false),
        form(
            "add group, group side",
            true,
            false,
            t ->
                t.POST("/organisationUnitGroups/" + t.group + "/organisationUnits/" + t.unassigned),
            false,
            false,
            true));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("formRequests")
  void formRequestChangesOneRowWithoutLoadingMembers(
      String name,
      boolean addition,
      boolean ofAssigned,
      Function<OrganisationUnitFormCollectionItemsControllerTest, HttpResponse> request,
      boolean inProgram,
      boolean inDataSet,
      boolean inGroup) {
    JsonStats stats = changeWithoutLoadingMembers(() -> request.apply(this));

    assertEquals(addition ? 1 : 0, stats.getUpdated(), "updated");
    assertEquals(addition ? 0 : 1, stats.getDeleted(), "deleted");
    assertEquals(0, stats.getIgnored(), "ignored");
    assertAssignments(ofAssigned ? assigned : unassigned, inProgram, inDataSet, inGroup);
  }

  @Test
  void addingAssignedProgramFromOrgUnitSideIsIgnored() {
    JsonStats stats =
        changeWithoutLoadingMembers(
            () ->
                POST(
                    "/organisationUnits/" + assigned + "/programs",
                    "{'additions':[{'id':'" + program + "'}],'deletions':[]}"));

    assertEquals(0, stats.getUpdated());
    assertEquals(1, stats.getIgnored());
    assertAssignments(assigned, true, true, true);
  }

  private JsonStats changeWithoutLoadingMembers(java.util.function.Supplier<HttpResponse> request) {
    dbmsManager.clearSession();
    QueryCountDataSourceProxy.clearCapturedSql();

    JsonStats stats =
        request
            .get()
            .content(HttpStatus.OK)
            .as(JsonWebMessage.class)
            .getResponse()
            .as(JsonTypeReport.class)
            .getStats();

    for (String load : MEMBER_LOADS) {
      assertEquals(0, countCapturedSqlMatching(load), "statements matching: " + load);
    }
    return stats;
  }

  private void assertAssignments(
      String unit, boolean inProgram, boolean inDataSet, boolean inGroup) {
    dbmsManager.clearSession();
    JsonObject ou =
        GET(
                "/organisationUnits/{id}?fields=programs[id],dataSets[id],organisationUnitGroups[id]",
                unit)
            .content();
    assertEquals(inProgram, ids(ou, "programs").contains(program), "in program");
    assertEquals(inDataSet, ids(ou, "dataSets").contains(dataSet), "in data set");
    assertEquals(inGroup, ids(ou, "organisationUnitGroups").contains(group), "in group");
  }

  private static List<String> ids(JsonObject object, String property) {
    return object.getArray(property).asList(JsonObject.class).stream()
        .map(item -> item.getString("id").string())
        .toList();
  }

  private static Arguments form(
      String name,
      boolean addition,
      boolean ofAssigned,
      Function<OrganisationUnitFormCollectionItemsControllerTest, HttpResponse> request,
      boolean inProgram,
      boolean inDataSet,
      boolean inGroup) {
    return Arguments.of(name, addition, ofAssigned, request, inProgram, inDataSet, inGroup);
  }
}
