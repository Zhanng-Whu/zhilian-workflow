import React from 'react'
import ReactMarkdown from 'react-markdown'
import remarkGfm from 'remark-gfm'
import CodeBlock from './CodeBlock'

interface Props {
  text: string
  tone?: 'light' | 'dark'
}

export default function MarkdownRenderer({ text, tone = 'light' }: Props) {
  const dark = tone === 'dark'
  const styles = createStyles(dark)
  return (
    <div style={styles.root}>
      <ReactMarkdown 
        remarkPlugins={[remarkGfm]}
        components={{
          pre(props: any) {
            // We pass the raw node down to code, but since ReactMarkdown v9 puts the code block inside pre, 
            // we let the code component handle syntax highlighting.
            return <div className="markdown-pre" style={{ margin: '8px 0' }}>{props.children}</div>
          },
          code(props: any) {
            const {children, className, node, ...rest} = props
            const match = /language-(\w+)/.exec(className || '')
            const isInline = !match && !String(children).includes('\n')
            
            if (!isInline) {
              return (
                <CodeBlock code={String(children).replace(/\n$/, '')} language={match ? match[1] : 'text'} />
              )
            }
            return <code className={className} style={styles.inlineCode} {...rest}>{children}</code>
          },
          h1: ({node, ...props}) => <h1 style={{...styles.heading, fontSize: 16}} {...props} />,
          h2: ({node, ...props}) => <h2 style={{...styles.heading, fontSize: 15}} {...props} />,
          h3: ({node, ...props}) => <h3 style={{...styles.heading, fontSize: 14}} {...props} />,
          h4: ({node, ...props}) => <h4 style={{...styles.heading, fontSize: 13}} {...props} />,
          p: ({node, ...props}) => <p style={paragraphStyle} {...props} />,
          a: ({node, ...props}) => <a style={styles.link} target="_blank" rel="noreferrer" {...props} />,
          blockquote: ({node, ...props}) => <blockquote style={styles.quote} {...props} />,
          ul: ({node, ...props}) => <ul style={listStyle} {...props} />,
          ol: ({node, ...props}) => <ol style={listStyle} {...props} />,
          li: ({node, ...props}) => <li style={{ marginBottom: 4 }} {...props} />,
        }}
      >
        {text}
      </ReactMarkdown>
    </div>
  )
}

function createStyles(dark: boolean) {
  return {
    root: {
      fontSize: 13,
      lineHeight: 1.6,
      color: dark ? "var(--text)" : "var(--primary)",
      wordBreak: 'break-word',
    } as React.CSSProperties,
    heading: {
      color: dark ? "var(--text)" : "var(--primary)",
      fontWeight: 700,
      marginBottom: 8,
      marginTop: 12,
    } as React.CSSProperties,
    inlineCode: {
      background: dark ? 'rgba(255,255,255,0.16)' : "var(--surface)",
      border: dark ? '1px solid rgba(255,255,255,0.24)' : "1px solid var(--border)",
      borderRadius: 4,
      padding: '2px 6px',
      color: dark ? "var(--text)" : "var(--warning)",
      fontSize: 12,
      fontFamily: 'monospace',
    } as React.CSSProperties,
    quote: {
      margin: '10px 0',
      padding: '8px 12px',
      borderLeft: dark ? '4px solid rgba(255,255,255,0.65)' : "4px solid var(--primary-border)",
      background: dark ? 'rgba(255,255,255,0.12)' : "var(--surface)",
      color: dark ? "var(--text)" : "var(--primary)",
      borderRadius: '0 8px 8px 0',
    } as React.CSSProperties,
    link: {
      color: dark ? "var(--text)" : "var(--primary)",
      textDecoration: 'none',
    } as React.CSSProperties,
  }
}

const paragraphStyle: React.CSSProperties = {
  margin: '0 0 8px',
  whiteSpace: 'pre-wrap',
}

const listStyle: React.CSSProperties = {
  margin: '6px 0 12px 20px',
  padding: 0,
}
