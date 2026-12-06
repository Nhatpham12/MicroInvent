package com.microinvent.report.messaging;

import com.microinvent.common.context.TenantContext;
import com.microinvent.common.event.DomainEvent;
import com.microinvent.common.exception.BusinessException;
import com.microinvent.report.config.ReadModelQueueConfig;
import com.microinvent.report.readmodel.ReadModelEventWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Nhận event nghiệp vụ cho read model (T36), chọn DB theo tenant của event. Lỗi dữ liệu → DLQ, không requeue. */
@Component
public class ReadModelListener {

    private static final Logger log = LoggerFactory.getLogger(ReadModelListener.class);

    private final ReadModelEventWriter writer;

    public ReadModelListener(ReadModelEventWriter writer) {
        this.writer = writer;
    }

    @RabbitListener(queues = ReadModelQueueConfig.QUEUE)
    public void onEvent(DomainEvent event) {
        if (event == null || !StringUtils.hasText(event.eventId()) || !StringUtils.hasText(event.tenantId())
                || !StringUtils.hasText(event.eventType())) {
            throw new AmqpRejectAndDontRequeueException("Event thiếu eventId, eventType hoặc tenantId");
        }
        TenantContext.set(event.tenantId());
        try {
            if (!writer.write(event, writer.lookupProducts(event))) {
                log.debug("Bỏ qua event trùng {}", event.eventId());
            }
        } catch (IllegalArgumentException ex) {
            throw new AmqpRejectAndDontRequeueException(ex.getMessage(), ex);
        } catch (RuntimeException ex) {
            if (hasBusinessCause(ex)) {
                throw new AmqpRejectAndDontRequeueException(ex.getMessage(), ex);
            }
            throw ex;
        } finally {
            TenantContext.clear();
        }
    }

    private static boolean hasBusinessCause(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof BusinessException) {
                return true;
            }
        }
        return false;
    }
}
