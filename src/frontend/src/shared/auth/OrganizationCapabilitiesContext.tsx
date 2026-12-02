import React, { createContext, useContext, useMemo } from 'react'
const CapabilityContext = createContext<readonly string[]>([])
export function OrganizationCapabilitiesProvider({ capabilities, children }: { capabilities: readonly string[]; children: React.ReactNode }) {
  return <CapabilityContext.Provider value={capabilities}>{children}</CapabilityContext.Provider>
}
export function useOrganizationCapabilities() {
  const capabilities = useContext(CapabilityContext)
  return useMemo(() => ({ capabilities, can: (capability: string) => capabilities.includes(capability) }), [capabilities])
}
