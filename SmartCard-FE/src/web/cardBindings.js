// Backend bindings can outlive an archived or lost Oracle image.
export function missingCardBindings(view, inventory) {
  if (view.inventoryRead !== 'true' || view.cardManage !== 'true') return [];
  const available = new Set(inventory.map((card) => card.cardIdentifier));
  return Object.entries(view)
    .filter(([key, state]) => key.startsWith('state_') && state === 'ASSIGNED')
    .map(([key]) => key.slice('state_'.length))
    .filter((id) => !available.has(id))
    .map((cardIdentifier) => ({
      id: cardIdentifier,
      cardIdentifier,
      username: view[`userCode_${cardIdentifier}`] || 'Không rõ tài khoản',
    }));
}
