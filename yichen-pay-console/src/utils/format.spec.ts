import { describe, expect, it } from 'vitest'

import { formatAmount, formatTime, shortId, statusClass, statusLabel, todayIso } from './format'

describe('formatAmount', () => {
  it('按分转元并保留两位小数', () => {
    expect(formatAmount(12345, 'CNY')).toBe('123.45 CNY')
    expect(formatAmount(0, 'CNY')).toBe('0.00 CNY')
  })

  it('缺少金额时返回占位符', () => {
    expect(formatAmount(null, 'CNY')).toBe('-')
    expect(formatAmount(undefined, 'CNY')).toBe('-')
  })

  it('缺少币种时只返回金额', () => {
    expect(formatAmount(100)).toBe('1.00')
  })
})

describe('statusLabel 与 statusClass', () => {
  it('映射已知状态', () => {
    expect(statusLabel('SUCCEEDED')).toBe('成功')
    expect(statusClass('SUCCEEDED')).toBe('is-success')
    expect(statusLabel('AMOUNT_MISMATCH')).toBe('金额不一致')
    expect(statusClass('DEAD')).toBe('is-danger')
  })

  it('未知状态原样返回并使用默认样式', () => {
    expect(statusLabel('UNKNOWN')).toBe('UNKNOWN')
    expect(statusClass('UNKNOWN')).toBe('is-info')
  })

  it('空状态返回占位符', () => {
    expect(statusLabel(null)).toBe('-')
    expect(statusClass(undefined)).toBe('is-info')
  })
})

describe('shortId', () => {
  it('超长 ID 截断并追加省略号', () => {
    expect(shortId('abcdefghijklmnopqrstuvwxyz', 10)).toBe('abcdefghij…')
  })

  it('短 ID 原样返回', () => {
    expect(shortId('abc', 10)).toBe('abc')
  })

  it('空值返回占位符', () => {
    expect(shortId(null)).toBe('-')
  })
})

describe('formatTime', () => {
  it('格式化 ISO 时间', () => {
    expect(formatTime('2026-12-10T02:03:04Z')).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/)
  })

  it('无法解析时原样返回', () => {
    expect(formatTime('not-a-time')).toBe('not-a-time')
    expect(formatTime(null)).toBe('-')
  })
})

describe('todayIso', () => {
  it('返回 YYYY-MM-DD 格式', () => {
    expect(todayIso()).toMatch(/^\d{4}-\d{2}-\d{2}$/)
  })
})
