package com.campustrade.infra.mq;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** 上架事件投递到 ct.goods / goods.on-sale；MQ 不可用时不影响上架本身 */
class GoodsEventPublisherTest {

    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final GoodsEventPublisher publisher = new GoodsEventPublisher(rabbit);

    @Test
    void publishesOnSaleEvent() {
        publisher.onSale(301L);
        verify(rabbit).convertAndSend(RabbitConfig.GOODS_EXCHANGE, RabbitConfig.GOODS_ON_SALE_KEY,
                new GoodsOnSaleEvent(301L));
    }

    @Test
    void brokerDownDoesNotFailCaller() {
        doThrow(new AmqpConnectException(new RuntimeException("refused")))
                .when(rabbit).convertAndSend(anyString(), anyString(), any(Object.class));
        assertThatCode(() -> publisher.onSale(301L)).doesNotThrowAnyException();
    }
}
