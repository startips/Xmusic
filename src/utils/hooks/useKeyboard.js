import { useEffect, useState } from 'react'
import { Keyboard } from 'react-native'

let imeOpening = false
let imeTimer = null
const imeListeners = new Set()

const setImeOpening = (next) => {
  if (imeOpening === next) return
  imeOpening = next
  for (const fn of [...imeListeners]) fn(next)
}

export const notifyImeOpening = () => {
  if (typeof Keyboard.isVisible === 'function' && Keyboard.isVisible()) return
  if (imeTimer) clearTimeout(imeTimer)
  setImeOpening(true)
  imeTimer = setTimeout(() => {
    imeTimer = null
    if (!(typeof Keyboard.isVisible === 'function' && Keyboard.isVisible())) {
      setImeOpening(false)
    }
  }, 650)
}

export const notifyImeDismissed = () => {
  if (imeTimer) {
    clearTimeout(imeTimer)
    imeTimer = null
  }
  setImeOpening(false)
}

export default () => {
  const [shown, setShown] = useState(false)
  const [opening, setOpening] = useState(imeOpening)
  const [keyboardHeight, setKeyboardHeight] = useState(0)

  const handleKeyboardDidShow = e => {
    notifyImeDismissed()
    setShown(true)
    setKeyboardHeight(e.endCoordinates.height)
  }

  const handleKeyboardDidHide = () => {
    notifyImeDismissed()
    setShown(false)
    setKeyboardHeight(0)
  }

  useEffect(() => {
    imeListeners.add(setOpening)
    const keyboardDidShow = Keyboard.addListener('keyboardDidShow', handleKeyboardDidShow)
    const keyboardDidHide = Keyboard.addListener('keyboardDidHide', handleKeyboardDidHide)

    return () => {
      imeListeners.delete(setOpening)
      keyboardDidShow.remove()
      keyboardDidHide.remove()
    }
  }, [])

  return {
    keyboardShown: shown || opening,
    keyboardHeight,
  }
}
