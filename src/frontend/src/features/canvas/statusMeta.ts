export const STATUS_META: Record<string, {
  label: string
  phase: string
  detail: string
  color: string
  bg: string
  border: string
}> = {
  IDLE: {
    label: '待命',
    phase: '可接收任务',
    detail: '当前节点未执行；任务进度请查看目标与任务',
    color: "var(--success)",
    bg: '#ecfdf5',
    border: "var(--success-border)",
  },
  PROCESSING: {
    label: '执行中',
    phase: '正在调用 AI',
    detail: '正在读取上下文并处理任务',
    color: "var(--primary)",
    bg: '#eff6ff',
    border: "var(--primary-border)",
  },
  WAITING_INPUT: {
    label: '待输入',
    phase: '需要补充信息',
    detail: '等待真人或上级节点回复',
    color: "var(--warning)",
    bg: '#fffbeb',
    border: "var(--warning-border)",
  },
  WAITING_APPROVAL: {
    label: '待审批',
    phase: '等待人工确认',
    detail: '成果已提交，等待批准或驳回',
    color: "var(--violet)",
    bg: '#f5f3ff',
    border: "var(--border)",
  },
  ERROR: {
    label: '异常',
    phase: '执行失败',
    detail: '需要查看错误消息或责任人介入',
    color: "var(--danger)",
    bg: '#fef2f2',
    border: "var(--border)",
  },
}

export const EDGE_TYPE_COLORS: Record<string, string> = {
  CHAT: 'var(--primary)',
  APPROVAL_REQUEST: 'var(--warning)',
  APPROVAL_RESULT: 'var(--success)',
  HELP_REQUEST: 'var(--violet)',
  SYSTEM_ERROR: 'var(--danger)',
}
