'use strict';

const SALES_TAX_BASIS_POINTS = 825;

function checkout(lines) {
  if (!Array.isArray(lines)) throw new TypeError('Cart must be an array.');
  let subtotalCents = 0;
  for (const line of lines) {
    if (!line || !Number.isSafeInteger(line.priceCents) || line.priceCents < 0 || line.priceCents > 1_000_000)
      throw new RangeError('Price must be an integer from 0 through 1000000 cents.');
    if (!Number.isSafeInteger(line.quantity) || line.quantity < 1 || line.quantity > 100)
      throw new RangeError('Quantity must be an integer from 1 through 100.');
    subtotalCents += line.priceCents * line.quantity;
    if (subtotalCents > 100_000_000) throw new RangeError('Cart total exceeds the sample limit.');
  }
  const taxCents = Math.floor((subtotalCents * SALES_TAX_BASIS_POINTS + 5000) / 10_000);
  return { subtotalCents, taxCents, totalCents: subtotalCents + taxCents };
}

module.exports = { checkout };

if (require.main === module) {
  const cart = [{ priceCents: 500, quantity: 2 }];
  console.log(JSON.stringify(checkout(cart), null, 2));
}
