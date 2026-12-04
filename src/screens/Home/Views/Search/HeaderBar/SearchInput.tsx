import { useCallback, useRef, forwardRef, useImperativeHandle, useState } from 'react'
// import { StyleSheet } from 'react-native'
import Input, { type InputType, type InputProps } from '@/components/common/Input'
import { useI18n } from '@/lang'
import { notifyImeDismissed, notifyImeOpening } from '@/utils/hooks/useKeyboard'

export interface SearchInputProps {
  onChangeText: (text: string) => void
  onSubmit: (text: string) => void
  onBlur: () => void
  onTouchStart: () => void
}

export interface SearchInputType {
  setText: (text: string) => void
  // getText: () => string
  focus: () => void
  blur: () => void
}

export default forwardRef<SearchInputType, SearchInputProps>(({ onChangeText, onSubmit, onBlur, onTouchStart }, ref) => {
  const t = useI18n()
  const [text, setText] = useState('')
  const inputRef = useRef<InputType>(null)

  useImperativeHandle(ref, () => ({
    // getText() {
    //   return text.trim()
    // },
    setText(text) {
      setText(text)
    },
    focus() {
      inputRef.current?.focus()
    },
    blur() {
      inputRef.current?.blur()
    },
  }))

  const handleChangeText = (text: string) => {
    setText(text)
    onChangeText(text.trim())
  }

  const handleClearText = useCallback(() => {
    setText('')
    onChangeText('')
    onSubmit('')
  }, [onChangeText, onSubmit])

  const handleSubmit = useCallback<NonNullable<InputProps['onSubmitEditing']>>(({ nativeEvent: { text } }) => {
    onSubmit(text)
  }, [onSubmit])

  const handleFocus = useCallback(() => {
    notifyImeOpening()
  }, [])

  const handleBlur = useCallback(() => {
    notifyImeDismissed()
    onBlur()
  }, [onBlur])

  const handleTouchStart = useCallback(() => {
    notifyImeOpening()
    onTouchStart()
  }, [onTouchStart])

  return (
    <Input
      ref={inputRef}
      placeholder={t('search_input_placeholder')}
      value={text}
      onChangeText={handleChangeText}
      // style={{ ...styles.input, backgroundColor: theme['c-primary-input-background'] }}
      style={{ height: 46 }}
      onFocus={handleFocus}
      onBlur={handleBlur}
      onSubmitEditing={handleSubmit}
      onClearText={handleClearText}
      onTouchStart={handleTouchStart}
      clearBtn
    />
  )
})
