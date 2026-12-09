package com.omniai.channel;

import com.omniai.brain.BrainClient;
import com.omniai.brain.BrainProduct;
import com.omniai.brain.BrainResponse;
import com.omniai.brain.BrainTurn;
import com.omniai.brain.BrainRewrite;
import com.omniai.brain.BrainUsage;
import com.omniai.catalog.ProductCard;
import com.omniai.catalog.ProductSuggestions;
import com.omniai.common.BotReply;
import com.omniai.common.CanonicalMessage;
import com.omniai.common.ChannelType;
import com.omniai.common.ReplyMetrics;
import com.omniai.conversation.Conversation;
import com.omniai.conversation.ConversationHandoff;
import com.omniai.conversation.ConversationRecorder;
import com.omniai.conversation.ConversationTurnContext;
import com.omniai.conversation.TurnHistory;
import com.omniai.interest.CustomerInterests;
import com.omniai.interest.CustomerProductInterest;
import com.omniai.order.chat.ChatOrderPlacement;
import com.omniai.policy.PolicyEngine;
import com.omniai.policy.PolicyResult;
import com.omniai.policy.SentenceRepair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Luồng chung cho mọi kênh: tin chuẩn hóa -> lưu tin vào -> AI Brain -> Policy của kênh -> lưu câu ra
 * -> câu trả lời. Tin sàn được gắn khách đã liên kết; tin sàn có mã OMNI thì trả câu liên kết, không hỏi AI Brain
 * ({@link LinkCodeChat}, T-22.3). Owner: TuTM.
 */
@Service
public class MessageRouter {

    private static final Logger log = LoggerFactory.getLogger(MessageRouter.class);
    private static final int IDEMPOTENCY_CACHE_SIZE = 10_000;
    private static final Duration POLL = Duration.ofMillis(100);

    private final BrainClient brainClient;
    private final PolicyEngine policyEngine;
    private final ConversationRecorder recorder;
    private final TurnHistory history;
    private final ProductSuggestions suggestions;
    private final LinkCodeChat linkChat;
    private final IdempotencyStore store;
    private final IdempotencyConfig.IdempotencyProperties idem;
    private final ConversationHandoff handoff;
    private final ChatGuard guard;
    /** T-58.1: đọc gộp trạng thái nhân viên + lịch sử trong 1 transaction; null (test) thì đọc riêng như cũ. */
    private final ConversationTurnContext turnContext;
    /** T-59.2: ghi sản phẩm khách quan tâm (null trong test cũ thì bỏ qua). */
    private final CustomerInterests interests;
    /** T-59.4: lên đơn thay khách trong chat sàn (null trong test cũ thì giữ câu của brain). */
    private final ChatOrderPlacement orders;
    private final JsonMapper json = JsonMapper.builder().build();

    // Chống trùng 2 tầng. Trong instance: giữ future để request trùng đến khi lượt đầu chưa xong thì chờ và nhận
    // cùng câu trả lời, không gọi Brain lần 2 (T-11.4). Giữa các instance: khoá trong IdempotencyStore (Redis,
    // T-29.1); instance nhận trùng chờ câu trả lời mà instance kia ghi vào store.
    private final Map<String, CompletableFuture<BotReply>> processed = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CompletableFuture<BotReply>> eldest) {
                    return size() > IDEMPOTENCY_CACHE_SIZE;
                }
            });

    @Autowired
    public MessageRouter(BrainClient brainClient, PolicyEngine policyEngine, ConversationRecorder recorder, TurnHistory history,
                         ProductSuggestions suggestions, LinkCodeChat linkChat, IdempotencyStore store,
                         IdempotencyConfig.IdempotencyProperties idem, ConversationHandoff handoff, ChatGuard guard,
                         ConversationTurnContext turnContext, CustomerInterests interests, ChatOrderPlacement orders) {
        this.interests = interests;
        this.orders = orders;
        this.turnContext = turnContext;
        this.handoff = handoff == null ? ConversationHandoff.DISABLED : handoff;
        this.guard = guard == null ? ChatGuard.DISABLED : guard;
        this.store = store;
        this.idem = idem;
        this.brainClient = brainClient;
        this.policyEngine = policyEngine;
        this.recorder = recorder;
        this.history = history;
        this.suggestions = suggestions;
        this.linkChat = linkChat;
    }

    /** Test: không ghi sản phẩm quan tâm, không lên đơn hộ. */
    public MessageRouter(BrainClient brainClient, PolicyEngine policyEngine, ConversationRecorder recorder, TurnHistory history,
                         ProductSuggestions suggestions, LinkCodeChat linkChat, IdempotencyStore store,
                         IdempotencyConfig.IdempotencyProperties idem, ConversationHandoff handoff, ChatGuard guard,
                         ConversationTurnContext turnContext) {
        this(brainClient, policyEngine, recorder, history, suggestions, linkChat, store, idem, handoff, guard,
                turnContext, null, null);
    }

    /** Test: đọc trạng thái nhân viên và lịch sử riêng (không có ConversationTurnContext). */
    public MessageRouter(BrainClient brainClient, PolicyEngine policyEngine, ConversationRecorder recorder, TurnHistory history,
                         ProductSuggestions suggestions, LinkCodeChat linkChat, IdempotencyStore store,
                         IdempotencyConfig.IdempotencyProperties idem, ConversationHandoff handoff, ChatGuard guard) {
        this(brainClient, policyEngine, recorder, history, suggestions, linkChat, store, idem, handoff, guard, null);
    }

    /** Test: chống trùng với store cho trước, không rate limit. */
    public MessageRouter(BrainClient brainClient, PolicyEngine policyEngine, ConversationRecorder recorder, TurnHistory history,
                         ProductSuggestions suggestions, LinkCodeChat linkChat, IdempotencyStore store,
                         IdempotencyConfig.IdempotencyProperties idem, ConversationHandoff handoff) {
        this(brainClient, policyEngine, recorder, history, suggestions, linkChat, store, idem, handoff, null);
    }

    /** Test: chống trùng trong bộ nhớ. */
    public MessageRouter(BrainClient brainClient, PolicyEngine policyEngine, ConversationRecorder recorder, TurnHistory history,
                         ProductSuggestions suggestions, LinkCodeChat linkChat) {
        this(brainClient, policyEngine, recorder, history, suggestions, linkChat, new MemoryIdempotencyStore(),
                new IdempotencyConfig.IdempotencyProperties("memory", null, null, null), null, null);
    }

    /** Test: có rate limit / giới hạn độ dài (T-24.4). */
    MessageRouter(BrainClient brainClient, PolicyEngine policyEngine, ConversationRecorder recorder, ChatGuard guard) {
        this(brainClient, policyEngine, recorder, TurnHistory.NONE, null, null, new MemoryIdempotencyStore(),
                new IdempotencyConfig.IdempotencyProperties("memory", null, null, null), null, guard);
    }

    /** Test không cần mã liên kết. */
    public MessageRouter(BrainClient brainClient, PolicyEngine policyEngine, ConversationRecorder recorder, TurnHistory history,
                         ProductSuggestions suggestions) {
        this(brainClient, policyEngine, recorder, history, suggestions, null);
    }

    /** Test không cần thẻ sản phẩm (câu trả lời WEB có {@code products} rỗng). */
    public MessageRouter(BrainClient brainClient, PolicyEngine policyEngine, ConversationRecorder recorder, TurnHistory history) {
        this(brainClient, policyEngine, recorder, history, null);
    }

    /** Test và chỗ chưa cần các lượt trước. */
    public MessageRouter(BrainClient brainClient, PolicyEngine policyEngine, ConversationRecorder recorder) {
        this(brainClient, policyEngine, recorder, TurnHistory.NONE);
    }

    public BotReply handle(CanonicalMessage message) {
        // Khoá gắn cả người gửi (T-24.3, decisions #85): cùng messageId từ người khác không được nhận câu trả lời đã nhớ.
        String key = message.channel() + ":" + message.channelUserId() + ":" + message.messageId();
        CompletableFuture<BotReply> mine = new CompletableFuture<>();
        CompletableFuture<BotReply> earlier = processed.putIfAbsent(key, mine);
        if (earlier != null) {
            return await(earlier);
        }
        String storeKey = "router:" + key;
        try {
            BotReply reply;
            if (store.claim(storeKey, idem.ttl())) {
                try {
                    reply = process(message, key);
                } catch (RuntimeException e) {
                    store.release(storeKey);
                    throw e;
                }
                remember(storeKey, reply);
            } else {
                reply = awaitOtherInstance(storeKey);
            }
            mine.complete(reply);
            return reply;
        } catch (RuntimeException e) {
            // Lượt lỗi không được nhớ: kênh gửi lại thì xử lý lại. Request đang chờ nhận cùng lỗi.
            processed.remove(key, mine);
            mine.completeExceptionally(e);
            throw e;
        }
    }

    private void remember(String storeKey, BotReply reply) {
        try {
            store.complete(storeKey, json.writeValueAsString(reply), idem.ttl());
        } catch (RuntimeException e) {
            log.error("Không ghi được câu trả lời {} vào idempotency store: {}", storeKey, e.toString());
        }
    }

    /** Instance khác đang (hoặc đã) trả lời tin này: chờ câu trả lời nó ghi vào store, không gọi Brain lần 2. */
    private BotReply awaitOtherInstance(String storeKey) {
        long deadline = System.nanoTime() + idem.waitTimeout().toNanos();
        while (true) {
            Optional<String> done = store.result(storeKey);
            if (done.isPresent()) {
                return json.readValue(done.get(), BotReply.class);
            }
            if (System.nanoTime() > deadline) {
                throw new DuplicateInFlightException(storeKey, idem.waitTimeout());
            }
            try {
                Thread.sleep(POLL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new DuplicateInFlightException(storeKey, idem.waitTimeout());
            }
        }
    }

    /** Tin trùng mà lượt đầu (ở instance khác) chưa xong sau {@code wait-timeout}. */
    public static class DuplicateInFlightException extends RuntimeException {
        DuplicateInFlightException(String key, Duration waited) {
            super("Tin " + key + " đang được xử lý ở instance khác, chờ quá " + waited.toSeconds() + " s");
        }
    }

    private static BotReply await(CompletableFuture<BotReply> earlier) {
        try {
            return earlier.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw e;
        }
    }

    private BotReply process(CanonicalMessage incoming, String key) {
        long started = System.nanoTime(); // US-42: độ trễ tính từ lúc hub bắt đầu xử lý tin (sau chống trùng)
        // Cửa chặn rẻ (T-24.4): tin quá dài hoặc nhắn quá nhanh thì không gọi AI Brain, không ghi DB (chống phình khi spam).
        ChatGuard.Verdict verdict = guard.check(incoming);
        if (verdict != ChatGuard.Verdict.OK) {
            log.warn("Chặn tin {} của {} {}: {}", incoming.messageId(), incoming.channel(), incoming.channelUserId(), verdict);
            return switch (verdict) {
                case TOO_LONG -> fixedReply(incoming, guard.tooLongReply());
                case SLOW_DOWN -> fixedReply(incoming, ChatGuard.SLOW_DOWN_REPLY);
                default -> BotReply.silent(incoming.messageId(), incoming.channel());
            };
        }
        CanonicalMessage message = linkChat == null ? incoming : linkChat.withCustomer(incoming);
        // Lưu tin khách trước khi hỏi Brain: Brain treo hay lỗi thì tin vẫn còn (NFR-06). Mã OMNI bị che khi lưu.
        CanonicalMessage stored = linkChat == null ? message : linkChat.masked(message);
        record("tin vào", key, () -> recorder.inbound(stored));

        Optional<String> linkReply = linkChat == null ? Optional.empty() : linkChat.replyFor(message);
        if (linkReply.isPresent()) {
            PolicyResult checked = policyEngine.apply(message.channel(), linkReply.get());
            BotReply reply = new BotReply(message.messageId(), message.channel(), linkReply.get(), checked.finalText(),
                    checked.violations(), checked.blocked(), false);
            record("câu trả lời", key, () -> recorder.reply(stored, reply));
            return reply;
        }

        // US-35: nhân viên đang lo hội thoại này thì bot im (finalText rỗng, kênh không gửi gì, không lưu câu OUT).
        ConversationTurnContext.TurnContext context = turnContext(message);
        if (context != null ? context.humanInCharge() : humanInCharge(message)) {
            return BotReply.silent(message.messageId(), message.channel());
        }
        // Khách xin gặp người: câu cố định, không hỏi AI Brain, đưa vào hàng chờ.
        if (HumanRequest.matches(message.text())) {
            PolicyResult checked = policyEngine.apply(message.channel(), HumanRequest.REPLY);
            BotReply reply = new BotReply(message.messageId(), message.channel(), HumanRequest.REPLY,
                    checked.finalText(), checked.violations(), checked.blocked(), true);
            record("câu trả lời", key, () -> recorder.reply(stored, reply));
            requestHandoff(message, Conversation.HandoffReason.CUSTOMER_REQUEST);
            return reply;
        }

        BrainResponse brain = ask(message, context != null ? context.earlier() : earlierTurns(message));
        // T-59.4: khách nhờ lên đơn trên sàn thì hub lên đơn, câu trả lời là tóm tắt đơn do hub ghép (decisions #110).
        String draft = brain.reply();
        String orderId = null;
        if (brain.orderRequest() != null && orders != null && !brain.handoff()
                && ChatOrderPlacement.supports(message.channel())) {
            ChatOrderPlacement.Placement placed = placeOrder(message, brain);
            draft = placed.text();
            orderId = placed.orderId();
        }
        PolicyResult policy = policyEngine.apply(message.channel(), draft);
        BrainUsage rewriteUsage = null;
        if (policy.blocked() && !brain.handoff()) {
            // US-28: viết lại thay vì chặn cả câu. violations vẫn ghi luật đã bắt; blocked = false nghĩa là đã sửa được.
            PolicyResult blocked = policy;
            Repair repaired = repair(message, draft);
            rewriteUsage = repaired.usage();
            policy = repaired.text()
                    .map(text -> new PolicyResult(text, blocked.violations(), false))
                    .orElse(blocked);
        }
        BotReply reply = new BotReply(
                message.messageId(),
                message.channel(),
                draft,
                policy.finalText(),
                policy.violations(),
                policy.blocked(),
                brain.handoff(),
                productCards(message, brain, policy),
                orderId);
        recordInterest(message, brain.focusSku());

        ReplyMetrics metrics = metrics(brain, rewriteUsage, started);
        log.info("Trả lời {}:{} sau {} ms (provider={}, model={}, token vào={}, ra={})", message.channel(),
                message.messageId(), metrics.latencyMs(), metrics.provider(), metrics.model(), metrics.inputTokens(),
                metrics.outputTokens());
        record("câu trả lời", key, () -> recorder.reply(message, reply, metrics));
        if (brain.handoff()) {
            requestHandoff(message, Conversation.HandoffReason.BRAIN_ERROR);
        } else {
            brainRecovered(message);
        }
        return reply;
    }

    /**
     * Rẻ trước: bỏ câu vi phạm bằng code (0 token); không đủ thì nhờ brain viết lại đúng 1 lần, câu mới phải qua lại
     * luật kênh. Rỗng thì giữ câu fallback như trước (US-28, T-28.1, decisions #89).
     */
    private Repair repair(CanonicalMessage message, String draft) {
        Optional<String> cheap = SentenceRepair.dropBlockedSentences(policyEngine, message.channel(), draft);
        if (cheap.isPresent()) {
            return new Repair(cheap, null);
        }
        List<String> rules = policyEngine.violations(message.channel(), draft).stream()
                .map(v -> v.ruleId())
                .distinct()
                .map(id -> policyEngine.policyOf(message.channel()).rules().stream()
                        .filter(r -> r.id().equals(id)).map(r -> r.description()).findFirst().orElse(id))
                .toList();
        try {
            BrainRewrite rewritten = brainClient.rewrite(message, draft, rules);
            if (rewritten == null) {
                return new Repair(Optional.empty(), null);
            }
            return new Repair(rewritten.text()
                    .map(text -> policyEngine.apply(message.channel(), text))
                    .filter(result -> !result.blocked())
                    .map(PolicyResult::finalText), rewritten.usage());
        } catch (RuntimeException e) {
            log.warn("Viết lại câu {} lỗi: {}", message.messageId(), e.toString());
            return new Repair(Optional.empty(), null);
        }
    }

    /** Câu đã sửa (rỗng = không sửa được) + token của lượt brain viết lại (null nếu không gọi). */
    private record Repair(Optional<String> text, BrainUsage usage) {
    }

    private BotReply fixedReply(CanonicalMessage message, String text) {
        PolicyResult checked = policyEngine.apply(message.channel(), text);
        return new BotReply(message.messageId(), message.channel(), text, checked.finalText(), checked.violations(),
                checked.blocked(), false);
    }

    /**
     * Thẻ sản phẩm cho widget WEB (T-43.3): tra các SKU AI Brain gợi ý. Kênh sàn chỉ nhận chữ nên không tra; câu bị
     * policy chặn thì không có thẻ. Tra lỗi chỉ ghi log, câu trả lời vẫn đi.
     */
    private List<ProductCard> productCards(CanonicalMessage message, BrainResponse brain, PolicyResult policy) {
        if (suggestions == null || message.channel() != ChannelType.WEB || policy.blocked() || brain.products().isEmpty()) {
            return List.of();
        }
        try {
            return suggestions.cards(brain.products().stream().map(BrainProduct::sku).toList());
        } catch (RuntimeException e) {
            log.warn("Không tra được thẻ sản phẩm cho {}: {}", message.messageId(), e.toString());
            return List.of();
        }
    }

    private List<BrainTurn> earlierTurns(CanonicalMessage message) {
        try {
            List<BrainTurn> turns = history.before(message);
            return turns == null ? List.of() : turns;
        } catch (RuntimeException e) {
            log.error("Không đọc được lịch sử của {}: {}", message.messageId(), e.toString());
            return List.of();
        }
    }

    /**
     * Số đo của câu trả lời. Token = lượt /chat + lượt /rewrite nếu có (T-42.1 bổ sung): chi phí 1 câu gồm cả lần sửa
     * luật. Model lấy của lượt /chat, câu /chat không gọi LLM thì lấy của lượt viết lại.
     */
    static ReplyMetrics metrics(BrainResponse brain, BrainUsage rewrite, long startedNanos) {
        long ms = Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000);
        BrainUsage usage = brain.usage();
        String model = usage != null ? usage.model() : rewrite != null ? rewrite.model() : null;
        Integer in = sum(usage == null ? null : usage.inputTokens(), rewrite == null ? null : rewrite.inputTokens());
        Integer out = sum(usage == null ? null : usage.outputTokens(), rewrite == null ? null : rewrite.outputTokens());
        return new ReplyMetrics((int) Math.min(Integer.MAX_VALUE, ms), brain.provider(), model, in, out);
    }

    private static Integer sum(Integer a, Integer b) {
        if (a == null) {
            return b;
        }
        return b == null ? a : a + b;
    }

    private BrainResponse ask(CanonicalMessage message, List<BrainTurn> turns) {
        try {
            BrainResponse response = brainClient.ask(message, turns);
            return response != null ? response : BrainResponse.unavailable();
        } catch (RuntimeException e) {
            // HttpBrainClient đã tự bắt lỗi HTTP; đây là lưới cuối để khách không bị bỏ rơi.
            log.warn("AI Brain lỗi với tin {}: {}", message.messageId(), e.toString());
            return BrainResponse.unavailable();
        }
    }

    /** Đọc gộp lỗi (hoặc không có) thì trả null để đọc riêng từng phần như trước, mỗi phần có cách xử lý lỗi riêng. */
    private ConversationTurnContext.TurnContext turnContext(CanonicalMessage message) {
        if (turnContext == null) {
            return null;
        }
        try {
            return turnContext.load(message);
        } catch (RuntimeException e) {
            log.warn("Không đọc gộp được ngữ cảnh của {}, đọc riêng: {}", message.messageId(), e.toString());
            return null;
        }
    }

    /** Đọc trạng thái lỗi thì coi như bot vẫn trả lời: khách không bị bỏ rơi. */
    private boolean humanInCharge(CanonicalMessage message) {
        try {
            return handoff.humanInCharge(message);
        } catch (RuntimeException e) {
            log.error("Không đọc được trạng thái chuyển nhân viên của {}: {}", message.messageId(), e.toString());
            return false;
        }
    }

    /** Lỗi bất ngờ khi lên đơn: câu cố định, không lỗi cả lượt (khách vẫn nhận câu trả lời). */
    private ChatOrderPlacement.Placement placeOrder(CanonicalMessage message, BrainResponse brain) {
        try {
            return orders.place(message, brain.orderRequest());
        } catch (RuntimeException e) {
            log.error("Không lên được đơn cho {}: {}", message.messageId(), e.toString());
            return new ChatOrderPlacement.Placement(ChatOrderPlacement.FAILED_REPLY, null);
        }
    }

    /** T-59.2: khách đã biết là ai hỏi về đúng 1 sản phẩm thì ghi lại để kênh khác nhớ (lỗi chỉ ghi log). */
    private void recordInterest(CanonicalMessage message, String sku) {
        if (interests == null || message.customerId() == null || sku == null || sku.isBlank()) {
            return;
        }
        try {
            interests.record(message.customerId(), sku, message.channel(), CustomerProductInterest.Kind.ASKED);
        } catch (RuntimeException e) {
            log.error("Không ghi được sản phẩm quan tâm của {}: {}", message.messageId(), e.toString());
        }
    }

    /** Brain lỗi lượt trước thì hội thoại nằm hàng chờ; lượt này trả lời được thì gỡ ra (lỗi chỉ ghi log). */
    private void brainRecovered(CanonicalMessage message) {
        try {
            handoff.brainRecovered(message);
        } catch (RuntimeException e) {
            log.error("Không gỡ hàng chờ cho {}: {}", message.messageId(), e.toString());
        }
    }

    private void requestHandoff(CanonicalMessage message, Conversation.HandoffReason reason) {
        try {
            handoff.request(message, reason);
        } catch (RuntimeException e) {
            log.error("Không chuyển nhân viên được cho {}: {}", message.messageId(), e.toString());
        }
    }

    /** Lưu lỗi (DB sập...) chỉ ghi log, không chặn câu trả lời gửi khách. */
    private static void record(String what, String key, Runnable write) {
        try {
            write.run();
        } catch (RuntimeException e) {
            log.error("Không lưu được {} của {}: {}", what, key, e.toString());
        }
    }
}
