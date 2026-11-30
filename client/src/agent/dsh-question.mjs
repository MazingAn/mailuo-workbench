import { createElement, useLayoutEffect, useSyncExternalStore } from 'react'
import { createRoot } from 'react-dom/client'
import { defineStore } from '@deepseek-ai/dsh-client-store'
import { PendingQuestion } from '@deepseek-ai/dsh-client-ui-user-questions/src/client/contract/slots.ts'
import { QuestionComposer } from '@deepseek-ai/dsh-client-ui-user-questions/src/client/QuestionComposer.tsx'
import { createQuestionDraftStore } from '@deepseek-ai/dsh-client-ui-user-questions/src/client/draft-store.ts'
import { zh } from '@deepseek-ai/dsh-client-ui-user-questions/src/client/locales.ts'
import '@deepseek-ai/dsh-client-ui-theme/src/styles/design-platform.css'

const labels = {...zh, submit: '提交', submitting: '正在提交…', copy: '复制', copied: '已复制',
  'codeBlock.title': '代码', 'codeBlock.wrap': '自动换行', 'codeBlock.unwrap': '取消换行', 'markdown.footnotes': '脚注'}
const translate = (key, args = {}) => (labels[key] ?? key).replace(/\{(\w+)\}/g, (_, name) => String(args[name] ?? ''))

export function mountQuestion(element, sessionId, question, submit, hide) {
  const pending = new PendingQuestion(sessionId, [question], question.id)
  const store = defineStore({...createQuestionDraftStore().spec, persist: undefined}).create()
  pending.attachSeat({hide})
  pending.setState('continued')
  pending.attachRpc({
    async answer({answers}) {
      const item = answers[0]
      if (answers.length !== 1 || item.id !== question.id) return false
      const value = item.custom?.trim() || item.selected[0]
      if (!value || item.selected.length > 1) return false
      const offered = question.options.some(option => option.label === value)
      if (!item.custom && !offered) return false
      await submit(value, offered ? question.id : undefined)
      return true
    },
  })
  const root = createRoot(element)
  function WorkstationQuestion() {
    useLayoutEffect(() => {
      element.dataset.dshQuestion = question.id
      return () => { delete element.dataset.dshQuestion }
    }, [])
    return createElement(QuestionComposer, {
    matched: pending, t: translate, actions: store.actions,
    useStore: select => select(useSyncExternalStore(store.subscribe, store.getSnapshot)),
    useQuestionCard: (_, select) => select(useSyncExternalStore(pending.subscribe, pending.getSnapshot)),
    })
  }
  root.render(createElement(WorkstationQuestion))
  return () => { root.unmount(); pending.close() }
}
