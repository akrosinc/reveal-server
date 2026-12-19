package com.revealprecision.revealserver.enums;

import com.revealprecision.revealserver.exceptions.WrongEnumException;
import com.revealprecision.revealserver.exceptions.constant.Error;
import java.util.stream.Stream;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum ActionTitleEnum {
  RACD_REGISTER_FAMILY("RACD Register Family", LookupEntityTypeCodeEnum.LOCATION_CODE),
  MDA_DISPENSE("MDA Dispense", LookupEntityTypeCodeEnum.PERSON_CODE),
  MDA_ADHERENCE("MDA Adherence", LookupEntityTypeCodeEnum.PERSON_CODE),
  IRS("IRS", LookupEntityTypeCodeEnum.LOCATION_CODE),
  IRS_VERIFICATION("IRS Verification", LookupEntityTypeCodeEnum.LOCATION_CODE),
  CDD_SUPERVISION("CDD Supervision", LookupEntityTypeCodeEnum.LOCATION_CODE),
  CELL_COORDINATION("Cell Coordination", LookupEntityTypeCodeEnum.LOCATION_CODE),
  MDA_SURVEY("MDA Survey", LookupEntityTypeCodeEnum.LOCATION_CODE),
  HABITAT_SURVEY("Habitat Survey", LookupEntityTypeCodeEnum.LOCATION_CODE),
  LSM_HOUSEHOLD_SURVEY("LSM Household Survey", LookupEntityTypeCodeEnum.LOCATION_CODE),
  STRUCTURE_SURVEY("Structure Survey", LookupEntityTypeCodeEnum.LOCATION_CODE),
  RCD("RCD", LookupEntityTypeCodeEnum.LOCATION_CODE),
  RCD_MEMBER("RCD Member",LookupEntityTypeCodeEnum.PERSON_CODE),
  INDEX_CASE("Index Case", LookupEntityTypeCodeEnum.LOCATION_CODE),
  INDEX_CASE_MEMBER("Index Case Member", LookupEntityTypeCodeEnum.PERSON_CODE),
  SECONDARY_INDEX_CASE_MEMBER("Secondary Index Case Member", LookupEntityTypeCodeEnum.PERSON_CODE),
  SECONDARY_INDEX_CASE("Secondary Index Case", LookupEntityTypeCodeEnum.LOCATION_CODE),
  SCREENING("Screening", LookupEntityTypeCodeEnum.LOCATION_CODE),
  MDA_ONCHOCERCIASIS_SURVEY("MDA Onchocerciasis Survey", LookupEntityTypeCodeEnum.LOCATION_CODE),
  FAMILY_REGISTRATION("Family Registration", LookupEntityTypeCodeEnum.LOCATION_CODE),
  INDIVIDUAL_REGISTRATION("Individual Registration", LookupEntityTypeCodeEnum.PERSON_CODE),
  RAPID_COVERAGE("Rapid Coverage",LookupEntityTypeCodeEnum.LOCATION_CODE),
  RAPID_COVERAGE_STRUCTURE("Rapid Coverage Structure",LookupEntityTypeCodeEnum.LOCATION_CODE),
  ENROLMENT("Enrolment",LookupEntityTypeCodeEnum.LOCATION_CODE),
  ENROLMENT_STRUCTURE("Enrolment Structure",LookupEntityTypeCodeEnum.LOCATION_CODE),
  FOLLOWUP("Followup",LookupEntityTypeCodeEnum.LOCATION_CODE),
  FOLLOWUP_STRUCTURE("Followup Structure",LookupEntityTypeCodeEnum.LOCATION_CODE),
  DESTRUCTION("Destruction",LookupEntityTypeCodeEnum.LOCATION_CODE),

  // Titles use a plain ASCII hyphen: they are also keys (activity_level_config, device permissions, task code)
  S1_PLANNING_AND_MANAGEMENT("S1 - Planning and management",LookupEntityTypeCodeEnum.LOCATION_CODE),
  S2_LINKING_IMMUNISATION_SERVICES("S2 - Linking immunisation services",LookupEntityTypeCodeEnum.LOCATION_CODE),
  S4_SUPPORTIVE_SUPERVISION("S4 - Supportive supervision",LookupEntityTypeCodeEnum.LOCATION_CODE),
  S5_DATA_MONITORING("S5 - Data monitoring",LookupEntityTypeCodeEnum.LOCATION_CODE),
  S6_SUPPLEMENTARY_OUTREACH("S6 - Supplementary outreach",LookupEntityTypeCodeEnum.LOCATION_CODE);



  private final String actionTitle;
  private final LookupEntityTypeCodeEnum entityType;

  public static ActionTitleEnum lookup(String actionTitle) {
    return Stream.of(ActionTitleEnum.values())
        .filter(value -> value.getActionTitle().equals(actionTitle)).findFirst()
        .orElseThrow(() -> new WrongEnumException(
            String.format(Error.WRONG_ENUM, ActionTitleEnum.class.getSimpleName(), actionTitle)));
  }

}
