package com.ledgerguard;

import com.ledgerguard.repository.TransferIdempotencyRepository;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@TestConfiguration(proxyBeanMethods = false)
class IdempotencyClaimTestConfiguration {

    @Bean
    static IdempotencyClaimProbe idempotencyClaimProbe() {
        return new IdempotencyClaimProbe();
    }

    static class IdempotencyClaimProbe implements BeanPostProcessor {

        private final AtomicReference<Runnable> beforeInsert = new AtomicReference<>();
        private final AtomicInteger rejectedInserts = new AtomicInteger();

        void beforeNextInsert(Runnable action) {
            beforeInsert.set(action);
        }

        int rejectedInserts() {
            return rejectedInserts.get();
        }

        void reset() {
            beforeInsert.set(null);
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (!(bean instanceof TransferIdempotencyRepository)) {
                return bean;
            }

            ProxyFactory wrapper = new ProxyFactory(bean);
            wrapper.addAdvice((MethodInterceptor) invocation -> {
                if (!"saveAndFlush".equals(invocation.getMethod().getName())) {
                    return invocation.proceed();
                }
                Runnable action = beforeInsert.getAndSet(null);
                if (action != null) {
                    action.run();
                }
                try {
                    return invocation.proceed();
                } catch (DataIntegrityViolationException failure) {
                    rejectedInserts.incrementAndGet();
                    throw failure;
                }
            });
            return wrapper.getProxy();
        }
    }
}
