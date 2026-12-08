import { useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { usePrompts } from '../api/management'
import { AdminOnly } from '../components/AdminOnly'
import { IconPlus } from '../components/Icons'
import { PageHeader } from '../components/PageHeader'
import { PromptDetail } from '../components/prompts/PromptDetail'
import { PromptEditorDialog } from '../components/prompts/PromptEditorDialog'
import { PromptList } from '../components/prompts/PromptList'
import { QueryBoundary } from '../components/States'

export default function Prompts() {
  const prompts = usePrompts()
  const [params, setParams] = useSearchParams()
  const [creating, setCreating] = useState(false)
  const select = (name: string) => setParams({ name })

  return (
    <>
      <PageHeader title="Prompts" sub="Versioned templates. Callers send name@alias; moving an alias changes behavior with no deploy.">
        <AdminOnly><button className="btn primary with-icon" onClick={() => setCreating(true)}><IconPlus /> New prompt</button></AdminOnly>
      </PageHeader>
      <QueryBoundary query={prompts} isEmpty={(p) => p.length === 0} emptyText="No prompts yet. Create one to version your system prompts.">
        {(list) => {
          const selected = params.get('name') ?? list[0].name
          return (
            <div className="split">
              <PromptList prompts={list} selected={selected} onSelect={select} />
              <div className="split-main" key={selected}><PromptDetail name={selected} /></div>
            </div>
          )
        }}
      </QueryBoundary>
      {creating && <PromptEditorDialog name={null} initial={[{ role: 'system', content: '' }]} onClose={() => setCreating(false)} onSaved={(name) => { setCreating(false); select(name) }} />}
    </>
  )
}
