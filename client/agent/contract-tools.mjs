import { defineTool } from '@deepseek-ai/dsh-tools'
import { dialogueReply } from './contract-dialogue.mjs'

export const contractToolNames = ['contract_read_context', 'contract_validate_changes']

/** 工具仅操作本轮由 Java 授权读取的快照，不接收密钥、不持有提交 API。 */
export function registerContractTools(ctx, request) {
  const output = { schema: { type: 'json' }, render: (_args, value) => [{ type: 'text', text: JSON.stringify(value) }] }
  ctx.tools.register(defineTool({
    name: contractToolNames[0], description: '读取本轮已授权合同资料的一个分组及基准日，不修改资料。',
    parameters: { section: { type: 'string', required: true, description: 'identity、payments、milestones、technical 或 fulfillment' } },
    output, isConcurrencySafe: () => true,
    execute: async ({ section }) => {
      const facts = request.contract ?? {}
      const groups = {
        identity: ['title', 'number', 'partyA', 'partyB', 'signedOn', 'amount', 'currency', 'amountSource', 'summary', 'revision'],
        payments: ['payments'], milestones: ['milestones'], technical: ['technicalExcerpt', 'technicalSource', 'deliveryCycle'], fulfillment: ['lifecycle', 'fulfillmentStatus'],
      }
      if (!Object.hasOwn(groups, section)) return { error: '分组无效，请使用已声明的分组。' }
      return { referenceOn: facts.referenceOn, ...Object.fromEntries(groups[section].map(key => [key, facts[key] ?? null])) }
    },
  }))
  if (request.readOnly) return
  ctx.tools.register(defineTool({
    name: contractToolNames[1], description: '在客户端校验拟议草稿修改的字段、行号和日期。只返回建议，不保存或登记。',
    parameters: { proposal: { type: 'string', required: true, description: '与最终答复相同的 JSON：answer、section、changes。' } },
    output, isConcurrencySafe: () => true,
    execute: async ({ proposal }) => proposal.length > 32_000 ? { rejected: true, error: '修改建议过长' } : dialogueReply(proposal, request),
  }))
}
