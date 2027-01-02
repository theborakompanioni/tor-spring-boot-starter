package com.example.plain;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = "org.tbk.tor.enabled=false")
class TorDisabledTest {

    @Test
    void itShouldBeAnOrdinaryApplication(@Autowired ApplicationContext context, @Autowired Downloads downloads) {
        assertThat(List.of(context.getBeanDefinitionNames()), everyItem(not(startsWith("org.tbk.tor"))));
        assertThat(context.containsBean("torClient"), is(false));
        assertThat(context.containsBean("torHttpClient"), is(false));

        assertThat(downloads.client(false), is(notNullValue()));
        // no fallback to a client that does not use tor
        assertThrows(NoSuchBeanDefinitionException.class, () -> downloads.client(true));
    }
}
