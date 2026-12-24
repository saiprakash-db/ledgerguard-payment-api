package com.ledgerguard;

import com.ledgerguard.entity.PaymentTransaction;
import com.ledgerguard.repository.PaymentTransactionRepository;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

@TestConfiguration(proxyBeanMethods = false)
class TransferFailureTestConfiguration {

    @Bean
    static TransferFailureProbe transferFailureProbe() {
        return new TransferFailureProbe();
    }

    static class TransferFailureProbe implements BeanPostProcessor {

        private final AtomicReference<Consumer<PaymentTransaction>> afterSave = new AtomicReference<>();

        void afterNextSave(Consumer<PaymentTransaction> action) {
            afterSave.set(action);
        }

        void reset() {
            afterSave.set(null);
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (!(bean instanceof PaymentTransactionRepository)) {
                return bean;
            }

            ProxyFactory wrapper = new ProxyFactory(bean);
            wrapper.addAdvice((MethodInterceptor) invocation -> {
                Object result = invocation.proceed();
                if ("saveAndFlush".equals(invocation.getMethod().getName())
                        && result instanceof PaymentTransaction payment) {
                    Consumer<PaymentTransaction> action = afterSave.getAndSet(null);
                    if (action != null) {
                        action.accept(payment);
                    }
                }
                return result;
            });
            return wrapper.getProxy();
        }
    }
}
