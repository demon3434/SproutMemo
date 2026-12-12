/**
 * Guard modal backdrop clicks so dragging text or content out of a dialog
 * and releasing the mouse button on the backdrop never dismisses the modal.
 */
export function useBackdropClose(onClose) {
  let startedOnSelf = false;

  return {
    pointerdown(e) {
      startedOnSelf = e.target === e.currentTarget && (e.pointerType !== 'mouse' || e.button === 0);
    },
    pointerup(e) {
      if (e.target !== e.currentTarget) {
        startedOnSelf = false;
      }
    },
    pointercancel() {
      startedOnSelf = false;
    },
    click(e) {
      const shouldClose = startedOnSelf && e.target === e.currentTarget;
      startedOnSelf = false;
      if (shouldClose) {
        onClose(e);
      }
    },
  };
}

/**
 * Bind backdrop-only close handlers onto an imperative DOM overlay element.
 * Returns a cleanup callback that removes all listeners.
 */
export function bindBackdropClose(overlayEl, onClose) {
  const handlers = useBackdropClose(onClose);
  const events = ['pointerdown', 'pointerup', 'pointercancel', 'click'];
  for (const name of events) {
    overlayEl.addEventListener(name, handlers[name]);
  }
  return () => {
    for (const name of events) {
      overlayEl.removeEventListener(name, handlers[name]);
    }
  };
}

/**
 * Guard outside-click dismissal for floating popovers so dragging text out
 * of the popover and releasing outside never closes it prematurely.
 */
export function createOutsideClickGuard(getContainerEl, onOutside) {
  let startedOutside = false;

  const onPointerDown = (e) => {
    const el = getContainerEl();
    if (!el) {
      startedOutside = false;
      return;
    }
    const isPrimary = e.pointerType !== 'mouse' || e.button === 0;
    startedOutside = isPrimary && !el.contains(e.target);
  };

  const onPointerUp = (e) => {
    const el = getContainerEl();
    if (el && el.contains(e.target)) {
      startedOutside = false;
    }
  };

  const onPointerCancel = () => {
    startedOutside = false;
  };

  const onClick = (e) => {
    const el = getContainerEl();
    const shouldClose = startedOutside && el && !el.contains(e.target);
    startedOutside = false;
    if (shouldClose) {
      onOutside(e);
    }
  };

  return {
    attach() {
      document.addEventListener('pointerdown', onPointerDown);
      document.addEventListener('pointerup', onPointerUp);
      document.addEventListener('pointercancel', onPointerCancel);
      document.addEventListener('click', onClick);
    },
    detach() {
      startedOutside = false;
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('pointerup', onPointerUp);
      document.removeEventListener('pointercancel', onPointerCancel);
      document.removeEventListener('click', onClick);
    },
  };
}

