package vn.kma.idp.credential.service;

import java.util.*;
import org.springframework.stereotype.Service;
import vn.kma.idp.credential.repository.CardManagementRepository;
import vn.kma.idp.security.*;
import vn.kma.idp.shared.ApiException;

@Service
public class CardManagementService {
    private final CardManagementRepository repository;
    private final AccessService access;
    public CardManagementService(CardManagementRepository repository,AccessService access){this.repository=repository;this.access=access;}
    public Map<String,Object> list(UserPrincipal user,String account,int page,boolean history) {
        if(page<0||page>10000)throw new ApiException(400,"INVALID_PAGE");
        String target=account==null?user.accountId():account;
        if(!target.equals(user.accountId()))access.require(user,"card.inventory.read");
        var data=history?repository.history(target,page*50):repository.cards(target,page*50,access.has(user,"card.inventory.read"));
        return Map.of("data",data,"page",page);
    }
}
