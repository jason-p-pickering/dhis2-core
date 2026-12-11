/*
 * Copyright (c) 2004-2022, University of Oslo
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

import java.util.Map;
import org.hisp.dhis.category.CategoryOptionCombo;
import org.hisp.dhis.organisationunit.OrganisationUnit;
import org.hisp.dhis.system.deletion.DeletionVeto;
import org.hisp.dhis.system.deletion.JdbcDeletionHandler;
import org.springframework.stereotype.Component;

/**
 * Deletes the validation results of a deleted organisation unit or attribute option combo, and
 * vetoes the deletion of a validation rule that has validation results.
 *
 * <p>Uses SQL by id, so the validation results are not loaded. Validation results have no cache
 * region, and no other entity maps a collection of them.
 *
 * @author Stian Sandvold
 */
@Component
public class ValidationResultDeletionHandler extends JdbcDeletionHandler {
  private static final DeletionVeto VETO = new DeletionVeto(ValidationResult.class);

  @Override
  protected void register() {
    whenDeleting(ValidationRule.class, this::deleteValidationRule);
    whenDeleting(OrganisationUnit.class, this::deleteOrganisationUnit);
    whenDeleting(CategoryOptionCombo.class, this::deleteCategoryOptionCombo);
    whenVetoing(ValidationRule.class, this::allowDeleteValidationRule);
  }

  private void deleteValidationRule(ValidationRule validationRule) {
    delete(
        "delete from validationresult where validationruleid = :id",
        Map.of("id", validationRule.getId()));
  }

  private void deleteOrganisationUnit(OrganisationUnit organisationUnit) {
    delete(
        "delete from validationresult where organisationunitid = :id",
        Map.of("id", organisationUnit.getId()));
  }

  private void deleteCategoryOptionCombo(CategoryOptionCombo attributeOptionCombo) {
    delete(
        "delete from validationresult where attributeoptioncomboid = :id",
        Map.of("id", attributeOptionCombo.getId()));
  }

  private DeletionVeto allowDeleteValidationRule(ValidationRule validationRule) {
    return vetoIfExists(
        VETO,
        "select 1 from validationresult where validationruleid = :id limit 1",
        Map.of("id", validationRule.getId()));
  }
}
