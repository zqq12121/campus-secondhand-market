package com.campustrade.infra.mq;

import com.campustrade.config.AppProperties;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * 延时队列：消息投递到 ct.delay（direct），按类型路由到带 TTL 的队列；
 * 到期后死信转到 ct.timeout → ct.timeout.q，由 TimeoutListener 消费。
 *
 * <p>商品事件：投递到 ct.goods（topic），每个关心该事件的模块各绑一个队列，互不影响；
 * 消费重试耗尽后死信转到 ct.goods.dlx → ct.goods.dead，留待人工排查。
 */
@Configuration
public class RabbitConfig {

    public static final String DELAY_EXCHANGE = "ct.delay";
    public static final String TIMEOUT_EXCHANGE = "ct.timeout";
    public static final String TIMEOUT_QUEUE = "ct.timeout.q";
    public static final String TIMEOUT_KEY = "timeout";

    public static final String GOODS_EXCHANGE = "ct.goods";
    public static final String GOODS_DLX = "ct.goods.dlx";
    public static final String GOODS_DEAD_QUEUE = "ct.goods.dead";
    public static final String GOODS_ON_SALE_KEY = "goods.on-sale";
    public static final String WANT_MATCH_QUEUE = "ct.goods.on-sale.want-match";
    public static final String FOLLOW_NOTIFY_QUEUE = "ct.goods.on-sale.follow-notify";

    @Bean
    public MessageConverter rabbitMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public Declarables delayTopology(AppProperties props) {
        DirectExchange delay = new DirectExchange(DELAY_EXCHANGE, true, false);
        DirectExchange timeout = new DirectExchange(TIMEOUT_EXCHANGE, true, false);
        Queue timeoutQueue = QueueBuilder.durable(TIMEOUT_QUEUE).build();
        List<Declarable> list = new ArrayList<>(List.of(delay, timeout, timeoutQueue,
                BindingBuilder.bind(timeoutQueue).to(timeout).with(TIMEOUT_KEY)));
        for (DelayType t : DelayType.values()) {
            Queue q = QueueBuilder.durable(t.queueName(props.rules()))
                    .ttl((int) t.delay(props.rules()).toMillis())
                    .deadLetterExchange(TIMEOUT_EXCHANGE).deadLetterRoutingKey(TIMEOUT_KEY).build();
            // 路由键用队列名（含 TTL）：改时长后旧队列不再收到消息，避免同一消息被复制到新旧两个队列
            Binding b = BindingBuilder.bind(q).to(delay).with(q.getName());
            list.add(q);
            list.add(b);
        }
        return new Declarables(list);
    }

    @Bean
    public Declarables goodsEventTopology() {
        TopicExchange goods = new TopicExchange(GOODS_EXCHANGE, true, false);
        FanoutExchange dlx = new FanoutExchange(GOODS_DLX, true, false);
        Queue dead = QueueBuilder.durable(GOODS_DEAD_QUEUE).build();
        List<Declarable> list = new ArrayList<>(List.of(goods, dlx, dead, BindingBuilder.bind(dead).to(dlx)));
        for (String name : List.of(WANT_MATCH_QUEUE, FOLLOW_NOTIFY_QUEUE)) {
            Queue q = QueueBuilder.durable(name).deadLetterExchange(GOODS_DLX).build();
            list.add(q);
            list.add(BindingBuilder.bind(q).to(goods).with(GOODS_ON_SALE_KEY));
        }
        return new Declarables(list);
    }
}
