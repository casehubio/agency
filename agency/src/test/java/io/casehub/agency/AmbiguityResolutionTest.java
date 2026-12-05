package io.casehub.agency;

import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AmbiguityResolutionTest {

    @Test
    void nullableFromThrowsOnAmbiguous() {
        @SuppressWarnings("unchecked")
        Instance<String> instance = mock(Instance.class);
        when(instance.isAmbiguous()).thenReturn(true);
        when(instance.isResolvable()).thenReturn(false);

        assertThatThrownBy(() -> AgencyBeans.nullableFromForTest(instance))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Ambiguous");
    }

    @Test
    void optionalFromThrowsOnAmbiguous() {
        @SuppressWarnings("unchecked")
        Instance<String> instance = mock(Instance.class);
        when(instance.isAmbiguous()).thenReturn(true);
        when(instance.isResolvable()).thenReturn(false);

        assertThatThrownBy(() -> AgencyBeans.optionalFromForTest(instance))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Ambiguous");
    }

    @Test
    void nullableFromReturnsNullWhenUnsatisfied() {
        @SuppressWarnings("unchecked")
        Instance<String> instance = mock(Instance.class);
        when(instance.isAmbiguous()).thenReturn(false);
        when(instance.isResolvable()).thenReturn(false);

        assertThat(AgencyBeans.nullableFromForTest(instance)).isNull();
    }

    @Test
    void nullableFromReturnsBeanWhenResolvable() {
        @SuppressWarnings("unchecked")
        Instance<String> instance = mock(Instance.class);
        when(instance.isAmbiguous()).thenReturn(false);
        when(instance.isResolvable()).thenReturn(true);
        when(instance.get()).thenReturn("hello");

        assertThat(AgencyBeans.nullableFromForTest(instance)).isEqualTo("hello");
    }

    @Test
    void optionalFromReturnsEmptyWhenUnsatisfied() {
        @SuppressWarnings("unchecked")
        Instance<String> instance = mock(Instance.class);
        when(instance.isAmbiguous()).thenReturn(false);
        when(instance.isResolvable()).thenReturn(false);

        assertThat(AgencyBeans.optionalFromForTest(instance)).isEmpty();
    }

    @Test
    void optionalFromReturnsPresentWhenResolvable() {
        @SuppressWarnings("unchecked")
        Instance<String> instance = mock(Instance.class);
        when(instance.isAmbiguous()).thenReturn(false);
        when(instance.isResolvable()).thenReturn(true);
        when(instance.get()).thenReturn("hello");

        assertThat(AgencyBeans.optionalFromForTest(instance)).contains("hello");
    }
}
