package org.bahmni.reports.builder;

import org.apache.commons.lang3.reflect.FieldUtils;
import org.bahmni.reports.web.security.Privilege;

/*
 * Privilege.name has no setter (only the package-private getter), so building one for a test
 * means reaching into the field directly. That reflection call was copy-pasted at each call
 * site (BaseIntegrationTest, MainReportControllerTest, ReportAuthorizationTest, and now
 * MainReportControllerEmbeddedTomcatTest) -- this centralises it.
 */
public class PrivilegeBuilder {

    private final Privilege privilege = new Privilege();

    public PrivilegeBuilder withName(String name) throws IllegalAccessException {
        FieldUtils.writeField(privilege, "name", name, true);
        return this;
    }

    public Privilege build() {
        return privilege;
    }
}
