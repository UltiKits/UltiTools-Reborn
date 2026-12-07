package com.ultikits.testfixtures.existingbean;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;

@Configuration
public class ExistingBeanConfiguration {
    @Autowired
    private LifecycleBean existing;

    @Bean(name = "factoryAlias")
    public LifecycleBean existing() {
        return existing;
    }

    public static class LifecycleBean {
        private int initializations;
        private int destructions;

        @PostConstruct
        void initialize() {
            initializations++;
        }

        @PreDestroy
        void destroy() {
            destructions++;
        }

        public int initializations() {
            return initializations;
        }

        public int destructions() {
            return destructions;
        }

        public LifecycleBean self() {
            return this;
        }
    }
}
