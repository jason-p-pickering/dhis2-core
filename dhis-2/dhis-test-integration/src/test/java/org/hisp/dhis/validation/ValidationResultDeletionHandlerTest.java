/*
 * Copyright (c) 2004-2023, University of Oslo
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
package org.hisp.dhis.validation;

import static org.hisp.dhis.expression.Operator.equal_to;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.hisp.dhis.category.Category;
import org.hisp.dhis.category.CategoryCombo;
import org.hisp.dhis.category.CategoryOption;
import org.hisp.dhis.category.CategoryOptionCombo;
import org.hisp.dhis.category.CategoryService;
import org.hisp.dhis.common.DeleteNotAllowedException;
import org.hisp.dhis.expression.Expression;
import org.hisp.dhis.organisationunit.OrganisationUnit;
import org.hisp.dhis.organisationunit.OrganisationUnitService;
import org.hisp.dhis.period.MonthlyPeriodType;
import org.hisp.dhis.period.Period;
import org.hisp.dhis.period.PeriodService;
import org.hisp.dhis.period.PeriodType;
import org.hisp.dhis.test.config.QueryCountDataSourceProxy;
import org.hisp.dhis.test.integration.PostgresIntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tests that {@link ValidationResultDeletionHandler} removes only the validation results of the
 * deleted object, and that it does so without reading the validation result table.
 */
@Transactional
@ContextConfiguration(classes = {QueryCountDataSourceProxy.class})
class ValidationResultDeletionHandlerTest extends PostgresIntegrationTestBase {
  @Autowired private ValidationResultStore validationResultStore;

  @Autowired private ValidationRuleService validationRuleService;

  @Autowired private OrganisationUnitService organisationUnitService;

  @Autowired private PeriodService periodService;

  @Autowired private CategoryService categoryService;

  private ValidationRule ruleA;

  private ValidationRule ruleB;

  private OrganisationUnit ouA;

  private OrganisationUnit ouB;

  private CategoryOptionCombo cocA;

  private CategoryOptionCombo cocB;

  @BeforeEach
  void setUp() {
    PeriodType periodType = PeriodType.getPeriodTypeByName("Monthly");
    Period janPeriod =
        createPeriod(new MonthlyPeriodType(), getDate(2026, 1, 1), getDate(2026, 1, 31));
    Period febPeriod =
        createPeriod(new MonthlyPeriodType(), getDate(2026, 2, 1), getDate(2026, 2, 28));
    periodService.addPeriod(janPeriod);
    periodService.addPeriod(febPeriod);

    ouA = createOrganisationUnit('A');
    ouB = createOrganisationUnit('B');
    organisationUnitService.addOrganisationUnit(ouA);
    organisationUnitService.addOrganisationUnit(ouB);

    CategoryOption optionA = new CategoryOption("OptionA");
    CategoryOption optionB = new CategoryOption("OptionB");
    categoryService.addCategoryOption(optionA);
    categoryService.addCategoryOption(optionB);
    Category category = createCategory('A', optionA, optionB);
    categoryService.addCategory(category);
    CategoryCombo categoryCombo = createCategoryCombo('A', category);
    categoryService.addCategoryCombo(categoryCombo);
    cocA = createCategoryOptionCombo(categoryCombo, optionA);
    cocB = createCategoryOptionCombo(categoryCombo, optionB);
    categoryService.addCategoryOptionCombo(cocA);
    categoryService.addCategoryOptionCombo(cocB);

    ruleA =
        createValidationRule(
            'A',
            equal_to,
            new Expression("1", "A left"),
            new Expression("2", "A right"),
            periodType);
    ruleB =
        createValidationRule(
            'B',
            equal_to,
            new Expression("3", "B left"),
            new Expression("4", "B right"),
            periodType);
    validationRuleService.saveValidationRule(ruleA);
    validationRuleService.saveValidationRule(ruleB);

    // Results for every org unit, rule, period and attribute option combo, with a different left
    // side value in each row, so that each row can be told apart after a deletion.
    double value = 1;
    for (OrganisationUnit ou : List.of(ouA, ouB)) {
      for (ValidationRule rule : List.of(ruleA, ruleB)) {
        for (Period period : List.of(janPeriod, febPeriod)) {
          for (CategoryOptionCombo coc : List.of(cocA, cocB)) {
            validationResultStore.save(
                new ValidationResult(rule, period, ou, coc, value++, 0.0, 0));
          }
        }
      }
    }

    // The results of a deletion request were saved in earlier requests.
    entityManager.flush();
    entityManager.clear();
  }

  @Test
  void testDeleteOrganisationUnitDeletesOnlyItsResults() {
    Set<Double> keptValues = leftSideValues(ouB.getUid());
    assertEquals(8, keptValues.size());

    QueryCountDataSourceProxy.clearCapturedSql();
    organisationUnitService.deleteOrganisationUnit(
        organisationUnitService.getOrganisationUnit(ouA.getUid()));
    entityManager.flush();

    assertEquals(0, countValidationResultLoads());
    entityManager.clear();
    assertEquals(keptValues, allLeftSideValues());
  }

  @Test
  void testDeleteCategoryOptionComboDeletesOnlyItsResults() {
    Set<Double> keptValues =
        validationResultStore.getAll().stream()
            .filter(vr -> vr.getAttributeOptionCombo().getUid().equals(cocB.getUid()))
            .map(ValidationResult::getLeftsideValue)
            .collect(Collectors.toSet());
    assertEquals(8, keptValues.size());
    entityManager.clear();

    QueryCountDataSourceProxy.clearCapturedSql();
    categoryService.deleteCategoryOptionCombo(
        categoryService.getCategoryOptionCombo(cocA.getUid()));
    entityManager.flush();

    assertEquals(0, countValidationResultLoads());
    entityManager.clear();
    assertEquals(keptValues, allLeftSideValues());
  }

  @Test
  void testDeleteValidationRuleWithResultsIsVetoed() {
    ValidationRule rule = validationRuleService.getValidationRule(ruleA.getUid());

    QueryCountDataSourceProxy.clearCapturedSql();
    assertThrows(
        DeleteNotAllowedException.class, () -> validationRuleService.deleteValidationRule(rule));

    assertEquals(0, countValidationResultLoads());
  }

  private Set<Double> leftSideValues(String ouUid) {
    Set<Double> values =
        validationResultStore.getAll().stream()
            .filter(vr -> vr.getOrganisationUnit().getUid().equals(ouUid))
            .map(ValidationResult::getLeftsideValue)
            .collect(Collectors.toSet());
    entityManager.clear();
    return values;
  }

  private Set<Double> allLeftSideValues() {
    return validationResultStore.getAll().stream()
        .map(ValidationResult::getLeftsideValue)
        .collect(Collectors.toSet());
  }

  /**
   * Counts the statements that load validation result entities. Hibernate gives each selected
   * column an alias, so every query that loads {@link ValidationResult} objects contains this text.
   */
  private static long countValidationResultLoads() {
    return QueryCountDataSourceProxy.countCapturedSqlMatching("validationresultid as");
  }
}
