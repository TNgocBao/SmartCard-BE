import test from 'node:test';
import assert from 'node:assert/strict';
import { missingCardBindings } from '../src/web/cardBindings.js';

const view = {
  inventoryRead: 'true', cardManage: 'true',
  state_old: 'ASSIGNED', userCode_old: 'student2',
  state_present: 'ASSIGNED', userCode_present: 'student1',
  state_returned: 'RETURNED', state_revoked: 'REVOKED',
};

test('shows only active bindings whose Oracle image is absent', () => {
  assert.deepEqual(missingCardBindings(view, [{ cardIdentifier: 'present' }]), [
    { id: 'old', cardIdentifier: 'old', username: 'student2' },
  ]);
});

test('requires both inventory and management permissions', () => {
  assert.deepEqual(missingCardBindings({ ...view, inventoryRead: 'false' }, []), []);
  assert.deepEqual(missingCardBindings({ ...view, cardManage: 'false' }, []), []);
});

test('empty backend view has no orphaned bindings', () => {
  assert.deepEqual(missingCardBindings({}, []), []);
});
