'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { checkout } = require('./cart.cjs');

test('happy path: two units at $5.00 each plus rounded sales tax', () => {
  assert.deepEqual(checkout([{ priceCents: 500, quantity: 2 }]), {
    subtotalCents: 1000,
    taxCents: 83,
    totalCents: 1083
  });
});

test('edge case: empty cart has no charge', () => {
  assert.deepEqual(checkout([]), { subtotalCents: 0, taxCents: 0, totalCents: 0 });
});

test('edge case: a one-cent item rounds tax to zero', () => {
  assert.deepEqual(checkout([{ priceCents: 1, quantity: 1 }]), {
    subtotalCents: 1, taxCents: 0, totalCents: 1
  });
});

test('rejects fractional cents', () => {
  assert.throws(() => checkout([{ priceCents: 5.5, quantity: 1 }]), /Price must be an integer/);
});

test('rejects a zero quantity', () => {
  assert.throws(() => checkout([{ priceCents: 500, quantity: 0 }]), /Quantity must be an integer/);
});
