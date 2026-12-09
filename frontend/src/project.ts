export const projectStatuses = { PLANNED: '计划中', ACTIVE: '进行中', PAUSED: '暂停', COMPLETED: '已完成' }
export type ProjectStatus = keyof typeof projectStatuses

export interface Project {
  id: string
  name: string
  background: string
  goal: string
  sourceIdeaId: string | null
  sourceContent: string | null
  status: ProjectStatus
  plannedStart: string | null
  plannedEnd: string | null
  pauseReason: string
  resumeNote: string
  archivedAt: string | null
}
