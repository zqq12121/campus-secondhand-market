package com.campustrade.infra.mq;

import com.campustrade.common.TxUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 发布商品事件。事务提交后才投递，回滚的上架不会发出去；
 * 生产方不知道有哪些消费方，新增「上架后要做的事」只需再绑一个队列。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GoodsEventPublisher {

    private final RabbitTemplate rabbitTemplate;

    public void onSale(long goodsId) {
        GoodsOnSaleEvent event = new GoodsOnSaleEvent(goodsId);
        TxUtil.afterCommit(() -> {
            try {
                rabbitTemplate.convertAndSend(RabbitConfig.GOODS_EXCHANGE, RabbitConfig.GOODS_ON_SALE_KEY, event);
            } catch (AmqpException e) {
                // 上架本身已成功，只丢求购匹配和粉丝通知这类提醒，不影响交易
                log.error("商品上架事件投递失败 {}", event, e);
            }
        });
    }
}
