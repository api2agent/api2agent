import { useId } from 'react'
import type { ReactNode } from 'react'
import { fieldKey, groupFor, groupLabels, parameterSchema, typeLabel } from './model'
import type { FieldValues, Group, Operation, Parameter } from './model'

export function Status({ children, tone = 'neutral' }: { children: ReactNode; tone?: 'neutral' | 'success' | 'warning' | 'danger' | 'accent' }) {
  return <span className={`status status-${tone}`}>{children}</span>
}

export function ErrorNotice({ message }: { message: string }) {
  return message ? <p className="notice notice-error" role="alert" tabIndex={-1}>{message}</p> : null
}

export function Method({ method }: { method: string }) {
  return <span className={`method ${method === 'GET' || method === 'HEAD' ? 'method-read' : ''}`}>{method}</span>
}

export function JsonBlock({ value }: { value: unknown }) {
  return <pre tabIndex={0}>{JSON.stringify(value, null, 2)}</pre>
}

export function Mapping({ operation }: { operation: Operation }) {
  return <>
    {operation.parameters.length ? <div className="table-scroll" tabIndex={0}>
      <table>
        <caption className="sr-only">REST parameter mapping</caption>
        <thead><tr><th scope="col">Argument</th><th scope="col">REST location</th><th scope="col">Serialization</th><th scope="col">Presence</th></tr></thead>
        <tbody>{operation.parameters.map(parameter => <tr key={fieldKey(parameter)}>
          <td><code>parameters.{groupFor[parameter.location]}.{parameter.name}</code></td>
          <td>{groupLabels[groupFor[parameter.location]]}</td>
          <td><code>{parameter.style || '—'}{parameter.explode ? ' / explode' : ''}</code></td>
          <td>{parameter.required ? 'Required' : 'Optional'}</td>
        </tr>)}</tbody>
      </table>
    </div> : !operation.requestBody && <p className="muted">This operation accepts no request arguments.</p>}
    {operation.requestBody && <div className="response-codes">
      <span>{operation.requestBody.required ? 'Required request body' : 'Optional request body'}</span><code>{operation.requestBody.mediaType}</code>
    </div>}
    {operation.responses.length > 0 && <div className="response-codes">
      <span>Declared responses</span>
      {operation.responses.map(response => <code key={response.status} title={response.description}>{response.status}{response.mediaType ? ` ${response.mediaType}` : ''}</code>)}
    </div>}
  </>
}

interface TypedFieldsProps {
  parameters: Parameter[]
  values: FieldValues
  onChange: (values: FieldValues) => void
  fixed?: boolean
}

export function TypedFields({ parameters, values, onChange, fixed = false }: TypedFieldsProps) {
  const groups: Group[] = ['path', 'query', 'headers', 'cookies']
  function change(key: string, value?: string) {
    const next = { ...values }
    if (value === undefined) delete next[key]
    else next[key] = value
    onChange(next)
  }
  return <div className="argument-groups">
    {groups.map(group => {
      const entries = parameters.filter(parameter => groupFor[parameter.location] === group)
      return entries.length > 0 && <fieldset key={group} className="argument-group">
        <legend>{groupLabels[group]}</legend>
        {entries.map(parameter => <TypedField key={fieldKey(parameter)} parameter={parameter} value={values[fieldKey(parameter)]}
          onChange={value => change(fieldKey(parameter), value)} required={parameter.required} fixed={fixed} />)}
      </fieldset>
    })}
  </div>
}

function TypedField({ parameter, value, onChange, required, fixed }: {
  parameter: Parameter
  value?: string
  onChange: (value?: string) => void
  required: boolean
  fixed: boolean
}) {
  const id = useId()
  const schema = parameterSchema(parameter)
  const included = required || value !== undefined
  const help = schema.type === 'array' ? 'Enter a JSON array, including brackets.' : undefined
  const input = schema.type !== 'array' && schema.enum?.length
    ? <select id={id} value={value ?? ''} onChange={event => onChange(event.target.value)} required={!fixed && required} disabled={!included}>
      <option value="" disabled>Choose a value</option>{schema.enum.map(option => {
        const text = typeof option === 'string' ? option : JSON.stringify(option)
        return <option key={text} value={text}>{text}</option>
      })}
    </select>
    : schema.type === 'boolean'
    ? <select id={id} value={value ?? ''} onChange={event => onChange(event.target.value)} required={!fixed} disabled={!included}>
      <option value="" disabled>Choose true or false</option><option value="true">true</option><option value="false">false</option>
    </select>
    : <input id={id} type={schema.type === 'number' || schema.type === 'integer' ? 'number' : 'text'}
      step={schema.type === 'integer' ? '1' : schema.type === 'number' ? 'any' : undefined}
      min={schema.type === 'integer' || schema.type === 'number' ? schema.minimum : undefined}
      max={schema.type === 'integer' || schema.type === 'number' ? schema.maximum : undefined}
      minLength={schema.type === 'string' ? schema.minLength : undefined} maxLength={schema.type === 'string' ? schema.maxLength : undefined}
      onChange={event => onChange(event.target.value)} value={value ?? ''} disabled={!included}
      required={!fixed && included && (schema.type !== 'string' || value === undefined)} aria-describedby={help ? `${id}-hint` : undefined}
      autoComplete="off" spellCheck={false} />
  return <div className="typed-field">
    <div className="typed-label">
      <label htmlFor={id}>{parameter.name === 'id' ? 'ID' : parameter.name.replaceAll(/([a-z])([A-Z])/g, '$1 $2').replaceAll('_', ' ')} <span>{typeLabel(parameter)}{required ? ' · required' : ''}</span></label>
      {!required && <label className="check inline-check"><input type="checkbox" checked={included}
        onChange={event => onChange(event.target.checked ? '' : undefined)} />{fixed ? 'Fix' : 'Include'} <span className="sr-only">{parameter.name}</span></label>}
    </div>
    {input}
    {help && <small id={`${id}-hint`}>{help}</small>}
  </div>
}
