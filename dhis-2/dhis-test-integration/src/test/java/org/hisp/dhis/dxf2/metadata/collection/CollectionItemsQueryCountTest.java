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
package org.hisp.dhis.dxf2.metadata.collection;

import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.hibernate.Hibernate;
import org.hisp.dhis.common.BaseIdentifiableObject;
import org.hisp.dhis.common.IdentifiableObject;
import org.hisp.dhis.common.IdentifiableObjectManager;
import org.hisp.dhis.common.IdentifiableObjects;
import org.hisp.dhis.common.UID;
import org.hisp.dhis.common.event.CollectionMembershipChangedEvent;
import org.hisp.dhis.dataset.DataSet;
import org.hisp.dhis.feedback.TypeReport;
import org.hisp.dhis.organisationunit.OrganisationUnit;
import org.hisp.dhis.organisationunit.OrganisationUnitGroup;
import org.hisp.dhis.period.PeriodType;
import org.hisp.dhis.period.PeriodTypeEnum;
import org.hisp.dhis.program.Program;
import org.hisp.dhis.test.config.QueryCountDataSourceProxy;
import org.hisp.dhis.test.integration.PostgresIntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

/**
 * Guards the cost of changing an unloaded owning collection through the collection endpoints: the
 * statements against the join table and the invalidations of the owner's collection must not grow
 * with the number of items.
 *
 * @author Morten Svanæs <msvanaes@dhis2.org>
 */
@Transactional
@RecordApplicationEvents
@ContextConfiguration(classes = {QueryCountDataSourceProxy.class})
class CollectionItemsQueryCountTest extends PostgresIntegrationTestBase {
  private static final String JOIN_TABLE = "orgunitgroupmembers";
  private static final String MEMBERS_ROLE = OrganisationUnitGroup.class.getName() + ".members";
  private static final String GROUPS_ROLE = OrganisationUnit.class.getName() + ".groups";
  private static final int UNITS = 6;
  private static final String PROGRAM_JOIN_TABLE = "program_organisationunits";

  /**
   * Only the statement that loads the members of the collection selects from the aliased join table
   * (Hibernate derives the alias from the role name). The delete has no alias, and the membership
   * check of an unloaded set selects from the program and joins the join table.
   */
  private static final String MEMBER_HYDRATION = "from " + PROGRAM_JOIN_TABLE + " organisati";

  private static final String SOURCES_JOIN_TABLE = "datasetsource";

  /** As {@link #MEMBER_HYDRATION}, for the sources of a data set. */
  private static final String SOURCES_HYDRATION = "from " + SOURCES_JOIN_TABLE + " sources";

  @Autowired private CollectionService collectionService;
  @Autowired private IdentifiableObjectManager manager;
  @Autowired private ApplicationEvents events;

  private UID group;
  private final List<UID> units = new ArrayList<>();
  private UID program;
  private UID outsider;
  private UID dataSet;

  @BeforeEach
  void setUp() {
    OrganisationUnitGroup owner = createOrganisationUnitGroup('A');
    manager.save(owner);
    group = UID.of(owner);
    for (int i = 0; i < UNITS; i++) {
      OrganisationUnit unit = createOrganisationUnit((char) ('A' + i));
      manager.save(unit);
      units.add(UID.of(unit));
    }
    Program programOwner = createProgram('A');
    programOwner.setOrganisationUnits(
        Set.copyOf(units.stream().map(uid -> manager.get(OrganisationUnit.class, uid)).toList()));
    manager.save(programOwner);
    program = UID.of(programOwner);
    OrganisationUnit unassigned = createOrganisationUnit('Z');
    manager.save(unassigned);
    outsider = UID.of(unassigned);
    DataSet dataSetOwner = createDataSet('A', PeriodType.getPeriodType(PeriodTypeEnum.MONTHLY));
    units.forEach(
        uid -> dataSetOwner.addOrganisationUnit(manager.get(OrganisationUnit.class, uid)));
    manager.save(dataSetOwner);
    dataSet = UID.of(dataSetOwner);
  }

  @Test
  void addingProgramFromOrgUnitSideDoesNotLoadTheCollection() throws Exception {
    TypeReport report = changeFromOrgUnitSide(outsider, "programs", program, true);

    assertEquals(1, report.getStats().updated());
    assertEquals(0, QueryCountDataSourceProxy.countCapturedSqlMatching(MEMBER_HYDRATION));
    assertProgramHasUnit(outsider, true);
  }

  @Test
  void removingProgramFromOrgUnitSideDoesNotLoadTheCollection() throws Exception {
    TypeReport report = changeFromOrgUnitSide(units.get(0), "programs", program, false);

    assertEquals(1, report.getStats().deleted());
    assertEquals(0, QueryCountDataSourceProxy.countCapturedSqlMatching(MEMBER_HYDRATION));
    assertProgramHasUnit(units.get(0), false);
  }

  @Test
  void addingExistingProgramFromOrgUnitSideIsIgnored() throws Exception {
    TypeReport report = changeFromOrgUnitSide(units.get(0), "programs", program, true);

    assertEquals(0, report.getStats().updated());
    assertEquals(1, report.getStats().ignored());
    assertEquals(
        0, QueryCountDataSourceProxy.countCapturedSqlMatching("insert into " + PROGRAM_JOIN_TABLE));
  }

  @Test
  void addingDataSetFromOrgUnitSideDoesNotLoadTheCollection() throws Exception {
    TypeReport report = changeFromOrgUnitSide(outsider, "dataSets", dataSet, true);

    assertEquals(1, report.getStats().updated());
    assertEquals(0, QueryCountDataSourceProxy.countCapturedSqlMatching(SOURCES_HYDRATION));
  }

  @Test
  void removingDataSetFromOrgUnitSideDoesNotLoadTheCollection() throws Exception {
    TypeReport report = changeFromOrgUnitSide(units.get(0), "dataSets", dataSet, false);

    assertEquals(1, report.getStats().deleted());
    assertEquals(0, QueryCountDataSourceProxy.countCapturedSqlMatching(SOURCES_HYDRATION));
  }

  @Test
  void removingProgramOrgUnitDoesNotLoadTheCollection() throws Exception {
    TypeReport report = deleteProgramUnits(List.of(units.get(0)));

    assertEquals(1, report.getStats().deleted());
    assertEquals(
        0,
        QueryCountDataSourceProxy.countCapturedSqlMatching(MEMBER_HYDRATION),
        "the org units of the program must not be loaded");
    // one query reads the membership of the item, one JDBC batch deletes the row
    assertEquals(2, QueryCountDataSourceProxy.countCapturedSqlMatching(PROGRAM_JOIN_TABLE));
  }

  @Test
  void removingAbsentProgramOrgUnitIsIgnored() throws Exception {
    TypeReport report = deleteProgramUnits(List.of(outsider));

    assertEquals(0, report.getStats().deleted());
    assertEquals(1, report.getStats().ignored());
    assertEquals(0, QueryCountDataSourceProxy.countCapturedSqlMatching(MEMBER_HYDRATION));
    assertEquals(
        0,
        QueryCountDataSourceProxy.countCapturedSqlMatching("delete from " + PROGRAM_JOIN_TABLE),
        "nothing to delete");
  }

  @Test
  void itemCountDoesNotScaleJoinTableStatements() throws Exception {
    // one query reads the membership of all items, one JDBC batch writes all rows
    assertEquals(2, countJoinTableStatements(units, List.of()), "adding " + UNITS + " members");
    assertEquals(2, countJoinTableStatements(List.of(), units), "removing " + UNITS + " members");
  }

  @Test
  void ownerCollectionIsInvalidatedOncePerCall() throws Exception {
    TypeReport report = merge(units, List.of());

    assertEquals(UNITS, report.getStats().updated());
    Map<String, Long> invalidations =
        events.stream(CollectionMembershipChangedEvent.class)
            .collect(groupingBy(CollectionMembershipChangedEvent::role, counting()));
    // every item has its own inverse collection, all rows share the collection of the owner
    assertEquals(Map.of(MEMBERS_ROLE, 1L, GROUPS_ROLE, (long) UNITS), invalidations);
  }

  private long countJoinTableStatements(List<UID> additions, List<UID> deletions) throws Exception {
    QueryCountDataSourceProxy.clearCapturedSql();
    merge(additions, deletions);
    return QueryCountDataSourceProxy.countCapturedSqlMatching(JOIN_TABLE);
  }

  /**
   * Adds the item to, or removes it from, a collection of the org unit that the item owns, and
   * checks that the item's own collection stays unloaded.
   */
  private TypeReport changeFromOrgUnitSide(UID unit, String property, UID item, boolean addition)
      throws Exception {
    clearSession();
    QueryCountDataSourceProxy.clearCapturedSql();
    OrganisationUnit owner = manager.get(OrganisationUnit.class, unit);
    List<IdentifiableObject> items = List.of(new BaseIdentifiableObject(item.getValue(), "", ""));
    TypeReport report =
        addition
            ? collectionService.addCollectionItems(owner, property, items)
            : collectionService.delCollectionItems(owner, property, items);

    Program programItem = manager.get(Program.class, program);
    DataSet dataSetItem = manager.get(DataSet.class, dataSet);
    assertFalse(
        Hibernate.isInitialized(programItem.getOrganisationUnits()),
        "organisation units of the program must stay unloaded");
    assertFalse(
        Hibernate.isInitialized(dataSetItem.getSources()),
        "sources of the data set must stay unloaded");
    return report;
  }

  private void assertProgramHasUnit(UID unit, boolean expected) {
    clearSession();
    assertEquals(
        expected,
        manager.get(Program.class, program).getOrganisationUnits().stream()
            .anyMatch(ou -> ou.getUid().equals(unit.getValue())));
  }

  private TypeReport deleteProgramUnits(List<UID> deletions) throws Exception {
    clearSession();
    QueryCountDataSourceProxy.clearCapturedSql();
    Program owner = manager.get(Program.class, program);
    TypeReport report =
        collectionService.delCollectionItems(
            owner,
            "organisationUnits",
            deletions.stream()
                .map(uid -> new BaseIdentifiableObject(uid.getValue(), "", ""))
                .toList());

    assertFalse(
        Hibernate.isInitialized(owner.getOrganisationUnits()),
        "organisation units must stay unloaded");
    return report;
  }

  private TypeReport merge(List<UID> additions, List<UID> deletions) throws Exception {
    clearSession();
    OrganisationUnitGroup owner = manager.get(OrganisationUnitGroup.class, group);
    IdentifiableObjects items = new IdentifiableObjects();
    items.setAdditions(
        additions.stream().map(uid -> new BaseIdentifiableObject(uid.getValue(), "", "")).toList());
    items.setDeletions(
        deletions.stream().map(uid -> new BaseIdentifiableObject(uid.getValue(), "", "")).toList());

    TypeReport report = collectionService.mergeCollectionItems(owner, "organisationUnits", items);

    assertFalse(Hibernate.isInitialized(owner.getMembers()), "members must stay unloaded");
    return report;
  }
}
