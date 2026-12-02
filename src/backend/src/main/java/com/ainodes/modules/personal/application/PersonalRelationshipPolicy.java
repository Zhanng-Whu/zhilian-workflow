package com.ainodes.modules.personal.application;
import com.ainodes.modules.identity.application.AccountRelationshipPolicy;
import org.springframework.stereotype.Component;

@Component
public class PersonalRelationshipPolicy implements AccountRelationshipPolicy {
    private final PersonalSupport support;
    public PersonalRelationshipPolicy(PersonalSupport support){this.support=support;}
    @Override public boolean isBlocked(String accountId,String otherAccountId){return support.blocked(accountId,otherAccountId);}
}
