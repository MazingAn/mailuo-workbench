package mailuo.workbench.platform.submission.api;

/**
 * 由所属领域实现。在复查会话、对象可见性和回执读权后，按完整键判重；
 * 相同请求返回原回执，同键异文拒绝。只有新写再检查写权、版本、规则和证据。
 * 实现须用持久唯一约束保护版本与幂等键，并将修订、引用、确认及回执一次写入
 * 同一份权威修订文档。并发竞争后须重查原键，再判定重放或冲突。
 */
@FunctionalInterface
public interface BusinessRevisionWriter<R> {
    Receipt append(Submission<R> submission);
}
