import MarkdownIt from 'markdown-it'

const markdown = new MarkdownIt({ html: false, breaks: true, linkify: true })

markdown.validateLink = href => /^https?:\/\//i.test(href) && URL.canParse(href)
markdown.renderer.rules.link_open = (tokens, index, options, _env, renderer) => {
  tokens[index].attrSet('target', '_blank')
  tokens[index].attrSet('rel', 'noopener noreferrer')
  return renderer.renderToken(tokens, index, options)
}

// A conversation may reference an image, but opening its history must not fetch it.
markdown.renderer.rules.image = (tokens, index, options, env, renderer) =>
  markdown.utils.escapeHtml(renderer.renderInlineAsText(tokens[index].children ?? [], options, env))

markdown.renderer.rules.table_open = () => '<div class="message-table-scroll"><table>'
markdown.renderer.rules.table_close = () => '</table></div>'

export function renderMessageMarkdown(text: string) {
  return markdown.render(text)
}

export function conversationTitle(prompt: string) {
  const tokens = markdown.parse(prompt.replace(/<对话附件\b[\s\S]*?<\/对话附件>/g, ''), {})
  const text = tokens.map(token => token.children
    ? markdown.renderer.renderInlineAsText(token.children, markdown.options, {})
    : token.content).filter(Boolean).join(' ').replace(/\s+/g, ' ').trim()
  return Array.from(text || '新对话').slice(0, 40).join('')
}
