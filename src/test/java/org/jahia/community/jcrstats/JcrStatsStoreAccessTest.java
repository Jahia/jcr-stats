package org.jahia.community.jcrstats;

import org.jahia.services.content.JCRNodeWrapper;
import org.junit.Test;

import javax.jcr.RepositoryException;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests for the read access rules that {@link JcrStatsComputer} applies to its store folder.
 */
public class JcrStatsStoreAccessTest {

    @Test
    public void storeIsReadableByServerAdministrationRolesOnly() throws RepositoryException {
        final JCRNodeWrapper store = mock(JCRNodeWrapper.class);
        when(store.getAclInheritanceBreak()).thenReturn(false);

        assertThat(JcrStatsComputer.restrictStoreAccess(store)).isTrue();

        verify(store).setAclInheritanceBreak(true);
        verify(store).grantRoles("g:site-privileged", Collections.singleton("privileged"));
    }

    @Test
    public void storeAccessRulesAreAppliedOnce() throws RepositoryException {
        final JCRNodeWrapper store = mock(JCRNodeWrapper.class);
        when(store.getAclInheritanceBreak()).thenReturn(true);

        assertThat(JcrStatsComputer.restrictStoreAccess(store)).isFalse();

        verify(store, never()).setAclInheritanceBreak(anyBoolean());
        verify(store, never()).grantRoles(anyString(), anySet());
    }
}
