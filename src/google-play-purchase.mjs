const publisher = 'https://androidpublisher.googleapis.com/androidpublisher/v3/applications/';

export const accessDays = 365;
export const annualAccessProduct = 'couteau_suisse_acces_365_jours';

/**
 * Validate the Publisher response before crediting access.
 * expectedAccountId must come from the server's authenticated account.
 */
export function readConfirmedPurchase(purchase, expectedAccountId, {allowTest = false} = {}) {
  const state = purchase?.purchaseStateContext?.purchaseState;
  if (!expectedAccountId || purchase?.obfuscatedExternalAccountId !== expectedAccountId) return {status: 'invalid'};
  if (state === 'PENDING') return {status: 'pending'};
  if (state !== 'PURCHASED' || (purchase.testPurchaseContext && !allowTest)) return {status: 'invalid'};

  const items = purchase.productLineItem;
  if (!Array.isArray(items) || items.length !== 1) return {status: 'invalid'};
  const [item] = items;
  const offer = item?.productOfferDetails;
  if (item?.productId !== annualAccessProduct || !offer || offer.quantity !== 1 ||
      offer.refundableQuantity !== 1 || offer.rentOfferDetails || offer.preorderOfferDetails) return {status: 'invalid'};

  const consumed = offer.consumptionState === 'CONSUMPTION_STATE_CONSUMED';
  if (!consumed && offer.consumptionState !== 'CONSUMPTION_STATE_YET_TO_BE_CONSUMED') return {status: 'invalid'};
  return {status: consumed ? 'consumed' : 'confirmed', days: accessDays, orderId: purchase.orderId ?? null};
}

export function googlePlayPurchases({packageName, getAccessToken, fetchPublisher = fetch}) {
  if (!/^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$/.test(packageName)) throw new TypeError('Invalid Android package');

  async function publisherRequest(path, method) {
    const token = await getAccessToken();
    const reply = await fetchPublisher(publisher + packageName + path, {
      method,
      headers: {authorization: 'Bearer ' + token},
      redirect: 'error',
      signal: AbortSignal.timeout(10000),
    });
    if (!reply.ok) throw new Error('Google Play Publisher returned HTTP ' + reply.status);
    return reply;
  }

  return {
    async verify(purchaseToken, accountId, options) {
      if (typeof purchaseToken !== 'string' || purchaseToken.length < 1 || purchaseToken.length > 4096) {
        return {status: 'invalid'};
      }
      const path = '/purchases/productsv2/tokens/' + encodeURIComponent(purchaseToken);
      const reply = await publisherRequest(path, 'GET');
      return readConfirmedPurchase(await reply.json(), accountId, options);
    },
    // Call only after the account's days and the purchase receipt have been committed together.
    async consume(purchaseToken) {
      if (typeof purchaseToken !== 'string' || purchaseToken.length < 1 || purchaseToken.length > 4096) {
        throw new TypeError('Invalid Google Play purchase token');
      }
      const path = '/purchases/products/' + annualAccessProduct + '/tokens/' + encodeURIComponent(purchaseToken);
      await publisherRequest(path + ':consume', 'POST');
    },
  };
}
