import SyntaxHighlighter from 'react-syntax-highlighter/dist/esm/prism'
import tomorrow from 'react-syntax-highlighter/dist/esm/styles/prism/tomorrow'

export default function HighlightedCode({ code, language }: { code: string; language: string }) {
  return <SyntaxHighlighter PreTag="div" language={language} style={tomorrow}
    customStyle={{ borderRadius: 8, fontSize: 12, margin: 0 }}>{code}</SyntaxHighlighter>
}
